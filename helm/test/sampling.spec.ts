/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

import { describe, expect, it } from 'vitest';
import { renderHelmChart } from './render-helm-chart';

/**
 * CON-018: a head sampler on a Snow-White service would turn the span_metrics connector's derived
 * counts and histograms into estimates scaled by a rate the metrics do not carry - silently. This
 * asserts the rendered workloads rather than any single template, so a sampler added to any chart
 * template fails here.
 * <p>
 * It does not prove a sampler is unreachable: the per-service 'additionalEnvs' passthrough can
 * carry one, deliberately, and policing that would mean policing every escape hatch. What this
 * guards is the chart's own defaults.
 */
describe('Sampling', () => {
  const collectContainers = (manifests: any[]): any[] =>
    manifests.flatMap((manifest) => {
      const podSpec =
        manifest?.spec?.template?.spec ??
        manifest?.spec?.jobTemplate?.spec?.template?.spec;

      return [
        ...(podSpec?.containers ?? []),
        ...(podSpec?.initContainers ?? []),
      ];
    });

  it('should not configure a head sampler on any workload', async () => {
    const manifests = await renderHelmChart({
      chartPath: 'charts/snow-white',
    });

    const containers = collectContainers(manifests);
    // guards against the assertion passing because nothing was collected
    expect(containers.length).toBeGreaterThan(5);

    for (const container of containers) {
      for (const { name, value } of container.env ?? []) {
        expect(name).not.toMatch(/^OTEL_TRACES_SAMPLER/);
        expect(String(value ?? '')).not.toMatch(/otel\.traces\.sampler/);
      }

      expect(JSON.stringify(container.args ?? [])).not.toMatch(
        /otel\.traces\.sampler/,
      );
    }
  });
});
