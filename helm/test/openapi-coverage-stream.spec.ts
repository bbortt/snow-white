/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

import { describe, it, expect } from 'vitest';
import { parseDocument } from 'yaml';
import { renderHelmChart } from './render-helm-chart';
import {
  expectToHaveDefaultLabelsForMicroservice,
  getPodSpec,
  getTemplateMetadata,
  isSubset,
} from './helpers';
import { defaultLogPattern } from './constants';

describe('OpenAPI Coverage Stream', () => {
  describe('Deployment', () => {
    const renderAndGetDeployment = async (manifests?: any[]) => {
      if (!manifests) {
        manifests = await renderHelmChart({
          chartPath: 'charts/snow-white',
        });
      }

      const deployment = manifests.find(
        (m) =>
          m.kind === 'Deployment' &&
          m.metadata.name === 'snow-white-openapi-coverage-stream-test-release',
      );
      expect(deployment).toBeDefined();

      return deployment;
    };

    it('should be kubernetes Deployment', async () => {
      const deployment = await renderAndGetDeployment();

      expect(deployment.apiVersion).toMatch('v1');
      expect(deployment.kind).toMatch('Deployment');

      const { metadata } = deployment;
      expect(metadata).toBeDefined();

      expect(metadata.name).toMatch(
        'snow-white-openapi-coverage-stream-test-release',
      );
    });

    it('should have default labels', async () => {
      const deployment = await renderAndGetDeployment();

      const { metadata } = deployment;
      expect(metadata).toBeDefined();

      expectToHaveDefaultLabelsForMicroservice(
        metadata.labels,
        'openapi-coverage-stream',
      );
    });

    it('should truncate long release name', async () => {
      const manifests = await renderHelmChart({
        chartPath: 'charts/snow-white',
        // 53 chars is the max length for Helm release names
        releaseName: 'very-long-test-release-name-that-exceeds-the-limit',
      });

      const deployment = manifests.find(
        (m) =>
          m.kind === 'Deployment' &&
          m.metadata.name ===
            'snow-white-openapi-coverage-stream-very-long-test-release-name',
      );

      expect(deployment).toBeDefined();
      expect(deployment.metadata.name).toHaveLength(62);
    });

    describe('replicas', () => {
      it('should deploy one replica by default', async () => {
        const deployment = await renderAndGetDeployment();

        expect(deployment.spec.replicas).toBe(1);
      });

      it('should override replica count from values', async () => {
        const replicas = 3;
        const deployment = await renderAndGetDeployment(
          await renderHelmChart({
            chartPath: 'charts/snow-white',
            values: {
              snowWhite: {
                openapiCoverageStream: {
                  replicas,
                },
              },
            },
          }),
        );

        expect(deployment.spec.replicas).toBe(replicas);
      });
    });

    describe('rollout', () => {
      it("should specify 'RollingUpdate' strategy", async () => {
        const deployment = await renderAndGetDeployment();

        const { spec } = deployment;
        expect(spec).toBeDefined();

        expect(spec.replicas).toBe(1);

        const { strategy } = spec;
        expect(strategy).toBeDefined();
        expect(strategy.type).toBe('RollingUpdate');
        expect(strategy.rollingUpdate).toBeDefined();
        expect(strategy.rollingUpdate.maxSurge).toBe('25%');
        expect(strategy.rollingUpdate.maxUnavailable).toBe(0);
      });

      it('should be possible to disable max surge using values', async () => {
        const deployment = await renderAndGetDeployment(
          await renderHelmChart({
            chartPath: 'charts/snow-white',
            values: {
              snowWhite: {
                rollout: {
                  maxSurge: 0,
                },
              },
            },
          }),
        );

        const { spec } = deployment;
        expect(spec).toBeDefined();

        expect(spec.strategy.rollingUpdate.maxSurge).toBe(0);
      });
    });

    describe('revisionHistoryLimit', () => {
      it('should be 3 by default', async () => {
        const deployment = await renderAndGetDeployment();

        const { spec } = deployment;
        expect(spec).toBeDefined();

        expect(spec.revisionHistoryLimit).toBe(3);
      });

      it('should adjust limit based on values', async () => {
        const revisionHistoryLimit = 1234;

        const deployment = await renderAndGetDeployment(
          await renderHelmChart({
            chartPath: 'charts/snow-white',
            values: {
              snowWhite: {
                revisionHistoryLimit,
              },
            },
          }),
        );

        const { spec } = deployment;
        expect(spec).toBeDefined();

        expect(spec.revisionHistoryLimit).toBe(revisionHistoryLimit);
      });
    });

    describe('selector', () => {
      it('should contain immutable labels', async () => {
        const deployment = await renderAndGetDeployment();

        const { spec } = deployment;
        expect(spec).toBeDefined();

        const { selector } = spec;
        expect(selector).toBeDefined();

        expect(selector.matchLabels).toStrictEqual({
          'app.kubernetes.io/component': 'openapi-coverage-stream',
          'app.kubernetes.io/instance': 'test-release',
          'app.kubernetes.io/name': 'openapi-coverage-stream',
          'app.kubernetes.io/part-of': 'snow-white',
        });
      });

      it('should select correct pod based on selector labels', async () => {
        const deployment = await renderAndGetDeployment();

        const { spec } = deployment;
        expect(spec).toBeDefined();

        const { template } = spec;
        expect(template).toBeDefined();

        const { metadata } = template;
        expect(metadata).toBeDefined();

        expect(
          isSubset(deployment.spec.selector.matchLabels, metadata.labels),
        ).toBe(true);
      });
    });

    describe('template metadata', () => {
      describe('annotations', () => {
        it('should not have any annotations by default', async () => {
          const metadata = await getTemplateMetadata(
            await renderAndGetDeployment(),
          );

          expect(metadata.annotations).toBeNull();
        });

        it('should include optional annotations', async () => {
          const podAnnotations = {
            foo: 'bar',
          };

          const metadata = await getTemplateMetadata(
            await renderAndGetDeployment(
              await renderHelmChart({
                chartPath: 'charts/snow-white',
                values: {
                  snowWhite: {
                    podAnnotations,
                  },
                },
              }),
            ),
          );

          expect(metadata.annotations).toStrictEqual(podAnnotations);
        });
      });

      it('should have default labels', async () => {
        const metadata = await getTemplateMetadata(
          await renderAndGetDeployment(),
        );

        expectToHaveDefaultLabelsForMicroservice(
          metadata.labels,
          'openapi-coverage-stream',
        );
      });
    });

    describe('template metadata', () => {
      describe('imagePullSecrets', () => {
        it('should have none by default', async () => {
          const deployment = await renderAndGetDeployment();

          const { spec } = deployment;
          expect(spec).toBeDefined();

          expect(spec.imagePullSecrets).toBeUndefined();
        });

        it('renders with custom image pull secret based on values', async () => {
          const token = 'something';
          const templateSpec = getPodSpec(
            await renderAndGetDeployment(
              await renderHelmChart({
                chartPath: 'charts/snow-white',
                values: {
                  global: {
                    imagePullSecrets: {
                      token,
                    },
                  },
                },
              }),
            ),
          );

          expect(templateSpec.imagePullSecrets).toStrictEqual({ token });
        });
      });

      describe('affinities', () => {
        it('should define hostname pod anti affinity by default', async () => {
          const templateSpec = getPodSpec(await renderAndGetDeployment());

          expect(templateSpec.affinity.nodeAffinity).toBeNull();
          expect(templateSpec.affinity.podAffinity).toBeNull();
          expect(templateSpec.affinity.podAntiAffinity).toStrictEqual({
            preferredDuringSchedulingIgnoredDuringExecution: [
              {
                podAffinityTerm: {
                  labelSelector: {
                    matchLabels: {
                      'app.kubernetes.io/component': 'openapi-coverage-stream',
                      'app.kubernetes.io/instance': 'test-release',
                      'app.kubernetes.io/name': 'openapi-coverage-stream',
                    },
                  },
                  topologyKey: 'kubernetes.io/hostname',
                },
                weight: 1,
              },
            ],
          });
        });

        it('should override all other affinities with custom affinity from values', async () => {
          const templateSpec = getPodSpec(
            await renderAndGetDeployment(
              await renderHelmChart({
                chartPath: 'charts/snow-white',
                values: {
                  affinity: {
                    myAffinity: {
                      just: 'an example',
                    },
                  },
                },
              }),
            ),
          );

          expect(templateSpec.affinity).toStrictEqual({
            myAffinity: {
              just: 'an example',
            },
          });
        });
      });
    });

    describe('containers', () => {
      it('should have only one (openapi-coverage-stream)', async () => {
        const templateSpec = getPodSpec(await renderAndGetDeployment());

        const { containers } = templateSpec;
        expect(containers).toHaveLength(1);

        expect(containers[0].name).toBe('openapi-coverage-stream');
      });

      describe('openapi-coverage-stream', () => {
        const renderAndGetOpenapiCoverageStreamContainer = async (
          manifests?: any[],
        ) => {
          const templateSpec = getPodSpec(
            await renderAndGetDeployment(manifests),
          );

          const { containers } = templateSpec;
          expect(containers).toBeDefined();

          return containers[0];
        };

        describe('image', () => {
          it('should be pulled from ghcr.io by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            expect(openapiCoverageStream.image).toBe(
              'ghcr.io/bbortt/snow-white/openapi-coverage-stream:v1.0.0',
            );
          });

          it('should adjust the image registry from values', async () => {
            const customRegistry = 'custom.registry';

            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      image: { registry: customRegistry },
                    },
                  },
                }),
              );

            expect(openapiCoverageStream.image).toBe(
              'custom.registry/bbortt/snow-white/openapi-coverage-stream:v1.0.0',
            );
          });

          it('should adjust the image tag from values', async () => {
            const customTag = 'custom.tag';

            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: { image: { tag: customTag } },
                    },
                  },
                }),
              );

            expect(openapiCoverageStream.image).toBe(
              'ghcr.io/bbortt/snow-white/openapi-coverage-stream:custom.tag',
            );
          });
        });

        describe('imagePullPolicy', () => {
          it('should pull images if they are not present by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            expect(openapiCoverageStream.imagePullPolicy).toBe('Always');
          });

          it('should adjust the image pull policy from values', async () => {
            const imagePullPolicy = 'my.policy';

            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    image: { pullPolicy: imagePullPolicy },
                  },
                }),
              );

            expect(openapiCoverageStream.imagePullPolicy).toBe(imagePullPolicy);
          });
        });

        describe('env', () => {
          it('should deploy 3+1+9 environment variables by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();
            expect(openapiCoverageStream.env).toHaveLength(13);
          });

          it('should include default log pattern', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const protocol = openapiCoverageStream.env.find(
              (env) => env.name === 'LOGGING_PATTERN_CONSOLE',
            );
            expect(protocol).toBeDefined();
            expect(protocol.value).toBe(defaultLogPattern);
          });

          it('should include configuration for the OTEL collector', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const protocol = openapiCoverageStream.env.find(
              (env) => env.name === 'OTEL_EXPORTER_OTLP_PROTOCOL',
            );
            expect(protocol).toBeDefined();
            expect(protocol.value).toBe('grpc');

            const endpoint = openapiCoverageStream.env.find(
              (env) => env.name === 'OTEL_EXPORTER_OTLP_ENDPOINT',
            );
            expect(endpoint).toBeDefined();
            expect(endpoint.value).toBe(
              'http://snow-white-otel-collector-test-release.default.svc.cluster.local.:4317',
            );
          });

          it('should calculate influxdb url by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const influxdbUrl = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_URL',
            );
            expect(influxdbUrl).toBeDefined();

            expect(influxdbUrl.value).toBe(
              'http://test-release-influxdb2.default.svc.cluster.local.:80',
            );
          });

          it('should override influxdb url from values', async () => {
            const endpoint = 'endpoint';
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: {
                        influxdb: {
                          endpoint,
                        },
                      },
                    },
                  },
                }),
              );

            const influxdbUrl = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_URL',
            );
            expect(influxdbUrl).toBeDefined();

            expect(influxdbUrl.value).toBe(endpoint);
          });

          it('should include influxdb org from values', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const influxdbOrg = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_ORG',
            );
            expect(influxdbOrg).toBeDefined();

            expect(influxdbOrg.value).toBe('snow-white');
          });

          it('should include influxdb bucket from values', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const influxdbBucket = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_BUCKET',
            );
            expect(influxdbBucket).toBeDefined();

            expect(influxdbBucket.value).toBe('snow-white');
          });

          it('should load influxdb token from chart secret by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const influxdbToken = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_TOKEN',
            );
            expect(influxdbToken).toBeDefined();

            const secretKeyRef = influxdbToken.valueFrom.secretKeyRef;
            expect(secretKeyRef).toBeDefined();

            expect(secretKeyRef.name).toBe('test-release-influxdb2-auth');
            expect(secretKeyRef.key).toBe('admin-token');
          });

          it('should override influxdb token with plain value from values', async () => {
            const token = 'plaintext-token';
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: {
                        influxdb: {
                          token,
                        },
                      },
                    },
                  },
                }),
              );

            const influxdbToken = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_TOKEN',
            );
            expect(influxdbToken).toBeDefined();
            expect(influxdbToken.value).toBe(token);
            expect(influxdbToken.valueFrom).toBeUndefined();
          });

          it('should override influxdb token from custom secret if defined', async () => {
            const existingSecret = 'influxdb-auth';
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    influxdb2: {
                      adminUser: {
                        existingSecret,
                      },
                    },
                  },
                }),
              );

            const influxdbToken = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_TOKEN',
            );
            expect(influxdbToken).toBeDefined();

            const secretKeyRef = influxdbToken.valueFrom.secretKeyRef;
            expect(secretKeyRef).toBeDefined();

            expect(secretKeyRef.name).toBe(existingSecret);
            expect(secretKeyRef.key).toBe('admin-token');
          });

          it('should use the existingSecret even when influxdb2 is disabled', async () => {
            const existingSecret = 'external-influxdb-auth';
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    influxdb2: {
                      enabled: false,
                      adminUser: {
                        existingSecret,
                      },
                    },
                  },
                }),
              );

            const influxdbToken = openapiCoverageStream.env.find(
              (env) => env.name === 'INFLUXDB_TOKEN',
            );
            expect(influxdbToken).toBeDefined();

            const secretKeyRef = influxdbToken.valueFrom.secretKeyRef;
            expect(secretKeyRef).toBeDefined();

            expect(secretKeyRef.name).toBe(existingSecret);
            expect(secretKeyRef.key).toBe('admin-token');
          });

          it('should fail when influxdb2 is disabled without an existingSecret and still in influxdb mode', async () => {
            await expect(() =>
              renderHelmChart({
                chartPath: 'charts/snow-white',
                values: {
                  influxdb2: {
                    enabled: false,
                  },
                  otelCollector: {
                    debug: { basic: true },
                    disableIngestion: true,
                  },
                },
              }),
            ).rejects.toThrow(
              "⚠ ERROR: 'influxdb2.enabled' is 'false' but no 'influxdb2.adminUser.existingSecret' is set — openapi-coverage-stream has no InfluxDB token to use.",
            );
          });

          describe('tempo backend', () => {
            it('should replace the influxdb env vars with TEMPO_URL when tempo.endpoint is set', async () => {
              const endpoint = 'http://tempo:3200';
              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: { endpoint },
                        },
                      },
                    },
                  }),
                );

              const tempoUrl = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_URL',
              );
              expect(tempoUrl).toBeDefined();
              expect(tempoUrl.value).toBe(endpoint);

              for (const name of [
                'INFLUXDB_URL',
                'INFLUXDB_ORG',
                'INFLUXDB_BUCKET',
                'INFLUXDB_TOKEN',
              ]) {
                expect(
                  openapiCoverageStream.env.find((env) => env.name === name),
                ).toBeUndefined();
              }
            });

            it('should not include optional tempo env vars when unset', async () => {
              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: { endpoint: 'http://tempo:3200' },
                        },
                      },
                    },
                  }),
                );

              for (const name of [
                'TEMPO_TOKEN',
                'TEMPO_USERNAME',
                'TEMPO_PASSWORD',
                'TEMPO_ORG_ID',
              ]) {
                expect(
                  openapiCoverageStream.env.find((env) => env.name === name),
                ).toBeUndefined();
              }
            });

            it('should include TEMPO_TOKEN when set', async () => {
              const token = 'my-token';
              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: { endpoint: 'http://tempo:3200', token },
                        },
                      },
                    },
                  }),
                );

              const tempoToken = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_TOKEN',
              );
              expect(tempoToken).toBeDefined();
              expect(tempoToken.value).toBe(token);
              expect(tempoToken.valueFrom).toBeUndefined();
            });

            it('should include TEMPO_TOKEN from secret when set', async () => {
              const tokenFromSecret = {
                name: 'my-grafana-tempo-credentials',
                key: 'grafana-tempo-token',
              };

              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: {
                            endpoint: 'http://tempo:3200',
                            tokenFromSecret,
                          },
                        },
                      },
                    },
                  }),
                );

              const tempoToken = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_TOKEN',
              );
              expect(tempoToken).toBeDefined();
              expect(tempoToken.value).toBeUndefined();
              expect(tempoToken.valueFrom).toStrictEqual({
                secretKeyRef: tokenFromSecret,
              });
            });

            it('should include TEMPO_USERNAME and TEMPO_PASSWORD when set', async () => {
              const username = 'snow-white';
              const password = 'my-password';

              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: {
                            endpoint: 'http://tempo:3200',
                            username,
                            password,
                          },
                        },
                      },
                    },
                  }),
                );

              const tempoUsername = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_USERNAME',
              );
              expect(tempoUsername).toBeDefined();
              expect(tempoUsername.value).toBe(username);

              const tempoPassword = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_PASSWORD',
              );
              expect(tempoPassword).toBeDefined();
              expect(tempoPassword.value).toBe(password);
              expect(tempoPassword.valueFrom).toBeUndefined();
            });

            it('should include TEMPO_USERNAME and TEMPO_PASSWORD from secret when set', async () => {
              const username = 'snow-white';
              const passwordFromSecret = {
                name: 'my-grafana-tempo-credentials',
                key: 'grafana-tempo-password',
              };

              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: {
                            endpoint: 'http://tempo:3200',
                            username,
                            passwordFromSecret,
                          },
                        },
                      },
                    },
                  }),
                );

              const tempoUsername = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_USERNAME',
              );
              expect(tempoUsername).toBeDefined();
              expect(tempoUsername.value).toBe(username);

              const tempoPassword = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_PASSWORD',
              );
              expect(tempoPassword).toBeDefined();
              expect(tempoPassword.value).toBeUndefined();
              expect(tempoPassword.valueFrom).toStrictEqual({
                secretKeyRef: passwordFromSecret,
              });
            });

            it('should include TEMPO_ORG_ID when set', async () => {
              const orgId = 'snow-white';
              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      snowWhite: {
                        openapiCoverageStream: {
                          tempo: { endpoint: 'http://tempo:3200', orgId },
                        },
                      },
                    },
                  }),
                );

              const tempoOrgId = openapiCoverageStream.env.find(
                (env) => env.name === 'TEMPO_ORG_ID',
              );
              expect(tempoOrgId).toBeDefined();
              expect(tempoOrgId.value).toBe(orgId);
            });

            it('should fail when both token and username/password are set', async () => {
              await expect(() =>
                renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: {
                        tempo: {
                          endpoint: 'http://tempo:3200',
                          token: 'my-token',
                          username: 'snow-white',
                        },
                      },
                    },
                  },
                }),
              ).rejects.toThrow(
                "⚠ ERROR: 'snowWhite.openapiCoverageStream.tempo.token'/'tokenFromSecret' is mutually exclusive with 'snowWhite.openapiCoverageStream.tempo.username'/'password'/'passwordFromSecret'!",
              );
            });

            it('should fail when username is set without password', async () => {
              await expect(() =>
                renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: {
                        tempo: {
                          endpoint: 'http://tempo:3200',
                          username: 'snow-white',
                        },
                      },
                    },
                  },
                }),
              ).rejects.toThrow(
                "⚠ ERROR: 'snowWhite.openapiCoverageStream.tempo.username' and 'snowWhite.openapiCoverageStream.tempo.password' must be set together!",
              );
            });

            it('should fail when password is set without username', async () => {
              await expect(() =>
                renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: {
                        tempo: {
                          endpoint: 'http://tempo:3200',
                          password: 'my-password',
                        },
                      },
                    },
                  },
                }),
              ).rejects.toThrow(
                "⚠ ERROR: 'snowWhite.openapiCoverageStream.tempo.username' and 'snowWhite.openapiCoverageStream.tempo.password' must be set together!",
              );
            });
          });

          it('should calculate api-index api base url', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const springDatasourceUrl = openapiCoverageStream.env.find(
              (env) =>
                env.name ===
                'SNOW_WHITE_OPENAPI_COVERAGE_STREAM_API-INDEX_BASE-URL',
            );
            expect(springDatasourceUrl).toBeDefined();

            expect(springDatasourceUrl.value).toBe(
              'http://snow-white-api-index-api-test-release.default.svc.cluster.local.:80',
            );
          });

          it('should calculate kafka bootstrap servers by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const springDatasourceUrl = openapiCoverageStream.env.find(
              (env) => env.name === 'SPRING_KAFKA_BOOTSTRAP_SERVERS',
            );
            expect(springDatasourceUrl).toBeDefined();

            expect(springDatasourceUrl.value).toBe(
              'snow-white-kafka-connect-test-release.default.svc.cluster.local.:9092',
            );
          });

          it('should override kafka bootstrap servers from values', async () => {
            const brokers = 'brokers';
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      kafka: {
                        brokers,
                      },
                    },
                  },
                }),
              );

            const springDatasourceUrl = openapiCoverageStream.env.find(
              (env) => env.name === 'SPRING_KAFKA_BOOTSTRAP_SERVERS',
            );
            expect(springDatasourceUrl).toBeDefined();

            expect(springDatasourceUrl.value).toBe(brokers);
          });

          it('should not derive api-index api base url from kafka brokers', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      kafka: {
                        brokers: 'my.kafka:9092',
                      },
                    },
                  },
                }),
              );

            const apiIndexBaseUrl = openapiCoverageStream.env.find(
              (env) =>
                env.name ===
                'SNOW_WHITE_OPENAPI_COVERAGE_STREAM_API-INDEX_BASE-URL',
            );
            expect(apiIndexBaseUrl).toBeDefined();

            expect(apiIndexBaseUrl.value).toBe(
              'http://snow-white-api-index-api-test-release.default.svc.cluster.local.:80',
            );
          });

          it.each([
            {
              otelCollector: {
                apiNameAttributeKey: 'custom-api-name',
              },
              envVarName:
                'SNOW_WHITE_OPENAPI_COVERAGE_STREAM_FILTERING_API-NAME-ATTRIBUTE-KEY',
              envVarValue: 'custom-api-name',
            },
            {
              otelCollector: {
                apiVersionAttributeKey: 'custom-api-version',
              },
              envVarName:
                'SNOW_WHITE_OPENAPI_COVERAGE_STREAM_FILTERING_API-VERSION-ATTRIBUTE-KEY',
              envVarValue: 'custom-api-version',
            },
            {
              otelCollector: {
                serviceNameAttributeKey: 'custom-service-name',
              },
              envVarName:
                'SNOW_WHITE_OPENAPI_COVERAGE_STREAM_FILTERING_SERVICE-NAME-ATTRIBUTE-KEY',
              envVarValue: 'custom-service-name',
            },
          ])(
            'should accept custom attribute key from values: $envVarName',
            async ({
              otelCollector,
              envVarName,
              envVarValue,
            }: {
              otelCollector: any;
              envVarName: string;
              envVarValue: string;
            }) => {
              const openapiCoverageStream =
                await renderAndGetOpenapiCoverageStreamContainer(
                  await renderHelmChart({
                    chartPath: 'charts/snow-white',
                    values: {
                      otelCollector,
                    },
                  }),
                );

              // 1 Logging + 2 OTEL + 1 JAVA_TOOL_OPTIONS + 9 default + 1 custom configuration
              expect(openapiCoverageStream.env).toHaveLength(14);

              const customEnv = openapiCoverageStream.env.find(
                (env) => env.name === envVarName,
              );
              expect(customEnv).toBeDefined();
              expect(customEnv.value).toBe(envVarValue);
            },
          );

          it('should accept additional environment variables', async () => {
            const additionalEnvs = [
              { name: 'author', value: 'bbortt' },
              { name: 'foo', value: 'bar' },
            ];

            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: { additionalEnvs },
                    },
                  },
                }),
              );

            // 1 Logging + 2 OTEL + 1 JAVA_TOOL_OPTIONS + 9 default + 2 additional
            expect(openapiCoverageStream.env).toHaveLength(15);

            const authorEnv = openapiCoverageStream.env.find(
              (env) => env.name === 'author',
            );
            expect(authorEnv).toBeDefined();
            expect(authorEnv.value).toBe('bbortt');

            const fooEnv = openapiCoverageStream.env.find(
              (env) => env.name === 'foo',
            );
            expect(fooEnv).toBeDefined();
            expect(fooEnv.value).toBe('bar');
          });
        });

        describe('ports', () => {
          it('should expose the actuator port only', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            expect(openapiCoverageStream.ports).toStrictEqual([
              {
                name: 'actuator',
                containerPort: 8090,
                protocol: 'TCP',
              },
            ]);
          });

          it('should not declare an http port, the main port serves nothing', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const portNames = openapiCoverageStream.ports.map(
              (port: any) => port.name,
            );

            expect(portNames).not.toContain('http');
          });
        });

        describe('resources', () => {
          it('should be deployed default resource quota', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            expect(openapiCoverageStream.resources).toStrictEqual({
              limits: {
                'ephemeral-storage': '2Gi',
                memory: '1Gi',
              },
              requests: {
                cpu: '0.5',
                'ephemeral-storage': '50Mi',
                memory: '1Gi',
              },
            });
          });

          it('should adjust resource request and limit based on values', async () => {
            const resources = {
              limits: {
                'ephemeral-storage': '1Gi',
                memory: '2Gi',
              },
              requests: {
                cpu: '3',
                'ephemeral-storage': '4Mi',
                memory: '5Gi',
              },
            };

            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    snowWhite: {
                      openapiCoverageStream: { resources },
                    },
                  },
                }),
              );

            expect(openapiCoverageStream.resources).toStrictEqual(resources);
          });
        });

        describe('probes', () => {
          it('should target the health surface on the actuator port', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            expect(openapiCoverageStream.startupProbe.httpGet).toStrictEqual({
              scheme: 'HTTP',
              path: '/actuator/health',
              port: 'actuator',
            });
            expect(openapiCoverageStream.readinessProbe.httpGet).toStrictEqual({
              scheme: 'HTTP',
              path: '/actuator/health/readiness',
              port: 'actuator',
            });
            expect(openapiCoverageStream.livenessProbe.httpGet).toStrictEqual({
              scheme: 'HTTP',
              path: '/actuator/health/liveness',
              port: 'actuator',
            });
          });

          it('should allow at least two minutes to join a consumer group before restarting', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            const { startupProbe } = openapiCoverageStream;

            const budgetSeconds =
              startupProbe.periodSeconds * startupProbe.failureThreshold;

            expect(budgetSeconds).toBeGreaterThanOrEqual(120);
          });

          it('should not poll readiness more often than liveness', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            // This service has no inbound traffic to withhold (SW-008), so readiness gates only
            // rollout progression - there is nothing a tighter threshold would protect.
            expect(
              openapiCoverageStream.readinessProbe.periodSeconds,
            ).toBeGreaterThanOrEqual(
              openapiCoverageStream.livenessProbe.periodSeconds,
            );
          });
        });

        describe('volumeMounts', () => {
          it('should mount temporary directory only by default', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer();

            expect(openapiCoverageStream.volumeMounts).toHaveLength(1);
          });

          it('should additionally mount jssecacerts if specified in values', async () => {
            const openapiCoverageStream =
              await renderAndGetOpenapiCoverageStreamContainer(
                await renderHelmChart({
                  chartPath: 'charts/snow-white',
                  values: {
                    jssecacerts: {
                      key: 'key',
                      secretName: 'secretName',
                    },
                  },
                }),
              );

            expect(openapiCoverageStream.volumeMounts).toHaveLength(2);

            expect(openapiCoverageStream.volumeMounts[1].name).toBe(
              'truststore',
            );
            expect(openapiCoverageStream.volumeMounts[1].mountPath).toBe(
              '/opt/java/lib/security',
            );
            expect(openapiCoverageStream.volumeMounts[1].readOnly).toBe(true);
          });
        });
      });
    });

    describe('volumes', () => {
      const renderAndGetVolumes = async (manifests?: any[]): Promise<any[]> => {
        const templateSpec = getPodSpec(
          await renderAndGetDeployment(manifests),
        );

        const { volumes } = templateSpec;
        expect(volumes).toBeDefined();

        return volumes;
      };

      it('should include temporary directory only by default', async () => {
        const volumes = await renderAndGetVolumes();

        expect(volumes).toHaveLength(1);
      });

      it('should fail if secret name is defined in values, but key is not', async () => {
        await expect(
          async () =>
            await renderAndGetVolumes(
              await renderHelmChart({
                chartPath: 'charts/snow-white',
                values: {
                  jssecacerts: {
                    secretName: 'secretName',
                  },
                },
              }),
            ),
        ).rejects.toThrow(
          "⚠ ERROR: You must set 'jssecacerts.key' to the secret key containing the jssecacerts value!",
        );
      });

      it('should additionally include jssecacerts if specified in values', async () => {
        const secretName = 'any-secret-name';
        const key = 'some-key';

        const volumes = await renderAndGetVolumes(
          await renderHelmChart({
            chartPath: 'charts/snow-white',
            values: {
              jssecacerts: {
                key,
                secretName,
              },
            },
          }),
        );

        expect(volumes).toHaveLength(2);

        expect(volumes[1].name).toBe('truststore');
        expect(volumes[1].secret.items).toHaveLength(1);
        expect(volumes[1].secret.items[0].key).toBe(key);
        expect(volumes[1].secret.items[0].path).toBe('jssecacerts');
        expect(volumes[1].secret.secretName).toBe(secretName);
      });
    });
  });

  describe('PodDisruptionBudget', () => {
    const renderAndGetPdb = async (manifests?: any[]) => {
      if (!manifests) {
        manifests = await renderHelmChart({
          chartPath: 'charts/snow-white',
        });
      }

      const pdb = manifests.find(
        (m) =>
          m.kind === 'PodDisruptionBudget' &&
          m.metadata.name === 'snow-white-openapi-coverage-stream-test-release',
      );
      expect(pdb).toBeDefined();
      return pdb;
    };

    it('should truncate long release name', async () => {
      const manifests = await renderHelmChart({
        chartPath: 'charts/snow-white',
        // 53 chars is the max length for Helm release names
        releaseName: 'very-long-test-release-name-that-exceeds-the-limit-12',
      });

      const pdb = manifests.find(
        (m) =>
          m.kind === 'PodDisruptionBudget' &&
          m.metadata.name ===
            'snow-white-openapi-coverage-stream-very-long-test-release-name',
      );

      expect(pdb).toBeDefined();
    });

    describe('selector', () => {
      it('should contain immutable labels', async () => {
        const pdb = await renderAndGetPdb();

        const { spec } = pdb;
        expect(spec).toBeDefined();

        const { selector } = spec;
        expect(selector).toBeDefined();

        expect(selector.matchLabels).toStrictEqual({
          'app.kubernetes.io/component': 'openapi-coverage-stream',
          'app.kubernetes.io/instance': 'test-release',
          'app.kubernetes.io/name': 'openapi-coverage-stream',
          'app.kubernetes.io/part-of': 'snow-white',
        });
      });

      it('should select correct pod based on selector labels', async () => {
        const manifests = await renderHelmChart({
          chartPath: 'charts/snow-white',
        });

        const pdb = await renderAndGetPdb();

        const deployment = manifests.find(
          (m) =>
            m.kind === 'Deployment' &&
            isSubset(pdb.spec.selector.matchLabels, m.metadata?.labels),
        );

        expect(deployment).toBeDefined();
      });
    });
  });
});
