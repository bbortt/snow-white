/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

import {
  HelmChartRenderParameters,
  renderHelmChart as originalRenderHelmChart,
} from './render-helm-chart';
import { expectToHaveDefaultLabelsForMicroservice } from './helpers';
import { merge } from 'lodash';

const renderHelmChart = (options: HelmChartRenderParameters): Promise<any[]> =>
  originalRenderHelmChart({
    ...merge(
      {
        values: {
          snowWhite: {
            host: 'localhost',
            httproute: { enabled: false },
            ingress: { enabled: true },
          },
        },
        withDefaultValues: false,
      },
      options,
    ),
  });

describe('Ingress', () => {
  const renderAndGetIngress = async (manifests?: any[]) => {
    if (!manifests) {
      manifests = await renderHelmChart({
        chartPath: 'charts/snow-white',
      });
    }

    const ingress = manifests.find(
      (m) =>
        m.kind === 'Ingress' && m.metadata.name === 'snow-white-test-release',
    );
    expect(ingress).toBeDefined();

    return ingress;
  };

  it('should be kubernetes Ingress', async () => {
    const ingress = await renderAndGetIngress();

    expect(ingress.apiVersion).toMatch('v1');
    expect(ingress.kind).toMatch('Ingress');
    expect(ingress.metadata.name).toMatch('snow-white-test-release');
  });

  it('should have default labels', async () => {
    const ingress = await renderAndGetIngress();

    const { metadata } = ingress;
    expect(metadata).toBeDefined();

    expectToHaveDefaultLabelsForMicroservice(metadata.labels, 'ingress');
  });

  it('should be the only exposed ingress', async () => {
    const manifests = await renderHelmChart({
      chartPath: 'charts/snow-white',
    });

    const ingress = manifests.filter((m) => m.kind === 'Ingress');
    expect(ingress).toBeDefined();
    expect(ingress).toHaveLength(1);
    expect(ingress[0].metadata.name).toBe('snow-white-test-release');
  });

  it('truncates long release name', async () => {
    const manifests = await renderHelmChart({
      chartPath: 'charts/snow-white',
      // 53 chars is the max length for Helm release names
      releaseName: 'very-long-test-release-name-that-exceeds-the-limit-12',
    });

    const ingress = manifests.find(
      (m) =>
        m.kind === 'Ingress' &&
        m.metadata.name ===
          'snow-white-very-long-test-release-name-that-exceeds-the-limit-1',
    );

    expect(ingress).toBeDefined();
  });

  it('is disabled by default', async () => {
    await expect(() =>
      originalRenderHelmChart({
        chartPath: 'charts/snow-white',
        withDefaultValues: false,
      }),
    ).rejects.toThrow(
      "ERROR: You must set one of 'snowWhite.httproute.enabled' or 'snowWhite.ingress.enabled'!",
    );
  });

  it('should throw error when Ingress is enabled but no public domain is set', async () => {
    await expect(() =>
      originalRenderHelmChart({
        chartPath: 'charts/snow-white',
        values: {
          snowWhite: {
            ingress: {
              enabled: true,
            },
          },
        },
        withDefaultValues: false,
      }),
    ).rejects.toThrow(
      "ERROR: You must set 'snowWhite.host' to the public URL!",
    );
  });

  describe('annotations', () => {
    it('should have none by default', async () => {
      const ingress = await renderAndGetIngress();

      const { metadata } = ingress;
      expect(metadata).toBeDefined();

      expect(metadata.annotations).toBeUndefined();
    });

    it('renders with custom annotations based on values', async () => {
      const annotations = {
        'nginx.ingress.kubernetes.io/rewrite-target': '/',
        'nginx.ingress.kubernetes.io/ssl-redirect': 'false',
      };

      const ingress = await renderAndGetIngress(
        await renderHelmChart({
          chartPath: 'charts/snow-white',
          values: {
            snowWhite: {
              ingress: {
                enabled: true,
                annotations,
              },
            },
          },
        }),
      );

      const { metadata } = ingress;
      expect(metadata).toBeDefined();

      expect(metadata.annotations).toStrictEqual(annotations);
    });
  });

  describe('ingressClassName', () => {
    it('should be nginx ingress by default', async () => {
      const ingress = await renderAndGetIngress();

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.ingressClassName).toBe('nginx');
    });

    it('should render with custom ingress class name based on values', async () => {
      const ingressClassName = 'custom-nginx';

      const ingress = await renderAndGetIngress(
        await renderHelmChart({
          chartPath: 'charts/snow-white',
          values: {
            snowWhite: {
              ingress: {
                className: ingressClassName,
                enabled: true,
              },
            },
          },
        }),
      );

      expect(ingress.spec.ingressClassName).toStrictEqual(ingressClassName);
    });
  });

  describe('tls', () => {
    it('should be enabled by default', async () => {
      const ingress = await renderAndGetIngress();

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.tls).toHaveLength(1);
      const tls = spec.tls[0];
      expect(tls.hosts).toHaveLength(1);
      expect(tls.hosts[0]).toBe('localhost');
    });

    it('can be disabled with values', async () => {
      const ingress = await renderAndGetIngress(
        await renderHelmChart({
          chartPath: 'charts/snow-white',
          values: {
            snowWhite: {
              ingress: {
                enabled: true,
                tls: false,
              },
            },
          },
        }),
      );

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.tls).toBeUndefined();
    });
  });

  describe('host mappings', () => {
    const expectPathToMapToApiGatewayService = (apiGatewayPath): void => {
      expect(apiGatewayPath.path).toBe('/');
      expect(apiGatewayPath.pathType).toBe('Prefix');
      expect(apiGatewayPath.backend.service.name).toBe(
        'snow-white-api-gateway-test-release',
      );
      expect(apiGatewayPath.backend.service.port.name).toBe('http');
    };

    it('should include otel-collector port 4318 mapping by default', async () => {
      const ingress = await renderAndGetIngress();

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.rules).toHaveLength(1);
      const rule = spec.rules[0];
      expect(rule.host).toBe('localhost');

      expect(rule.http.paths).toHaveLength(2);
      const otelCollectorPath = rule.http.paths[0];
      expect(otelCollectorPath.path).toBe('/v1/traces');
      expect(otelCollectorPath.pathType).toBe('Prefix');
      expect(otelCollectorPath.backend.service.name).toBe(
        'snow-white-otel-collector-test-release',
      );
      expect(otelCollectorPath.backend.service.port.name).toBe('http');
    });

    it('should disable otel-collector port mapping with properties', async () => {
      const ingress = await renderAndGetIngress(
        await renderHelmChart({
          chartPath: 'charts/snow-white',
          values: {
            otelCollector: {
              exposeThroughApiGateway: false,
            },
          },
        }),
      );

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.rules).toHaveLength(1);
      const rule = spec.rules[0];
      expect(rule.host).toBe('localhost');

      expect(rule.http.paths).toHaveLength(1);
      const apiGatewayPath = rule.http.paths[0];
      expectPathToMapToApiGatewayService(apiGatewayPath);
    });

    it('should disable otel-collector port mapping when disableIngestion is true', async () => {
      const ingress = await renderAndGetIngress(
        await renderHelmChart({
          chartPath: 'charts/snow-white',
          values: {
            otelCollector: {
              debug: { basic: true },
              disableIngestion: true,
            },
          },
        }),
      );

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.rules).toHaveLength(1);
      const rule = spec.rules[0];
      expect(rule.host).toBe('localhost');

      expect(rule.http.paths).toHaveLength(1);
      const apiGatewayPath = rule.http.paths[0];
      expectPathToMapToApiGatewayService(apiGatewayPath);
    });

    it('should map to api-gateway port 80 by default', async () => {
      const ingress = await renderAndGetIngress();

      const { spec } = ingress;
      expect(spec).toBeDefined();

      expect(spec.rules).toHaveLength(1);
      const rule = spec.rules[0];
      expect(rule.host).toBe('localhost');

      expect(rule.http.paths).toHaveLength(2);
      const apiGatewayPath = rule.http.paths[1];
      expectPathToMapToApiGatewayService(apiGatewayPath);
    });

    it('should adjust hostname based on values', async () => {
      const hostname = 'not-localhost';

      const ingress = await renderAndGetIngress(
        await renderHelmChart({
          chartPath: 'charts/snow-white',
          values: {
            snowWhite: {
              host: hostname,
              ingress: {
                enabled: true,
              },
            },
          },
        }),
      );

      expect(ingress.spec.tls).toHaveLength(1);
      const tls = ingress.spec.tls[0];
      expect(tls.hosts).toHaveLength(1);
      expect(tls.hosts[0]).toBe(hostname);

      expect(ingress.spec.rules).toHaveLength(1);
      const rule = ingress.spec.rules[0];
      expect(rule.host).toBe(hostname);
    });
  });
});
