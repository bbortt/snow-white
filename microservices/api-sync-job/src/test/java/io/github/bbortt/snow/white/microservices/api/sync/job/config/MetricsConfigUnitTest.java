/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.api.sync.job.config;

import static org.assertj.core.api.Assertions.assertThat;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.micrometer.core.instrument.Metrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith({ MockitoExtension.class })
class MetricsConfigUnitTest {

  private MetricsConfig fixture;

  @BeforeEach
  void beforeEachSetup() {
    fixture = new MetricsConfig();
  }

  @Nested
  class MeterRegistryTest {

    /**
     * Identity, not type: the agent's Micrometer bridge reads
     * {@code Metrics.globalRegistry} and nothing else, so any other registry -
     * however well it behaves in a test - holds meters that are never exported.
     */
    @Test
    @VerifiesSw(SwTraceables.SW_057_SYNC_CYCLE_COUNTS_BY_LOAD_STATUS)
    void exposesTheGlobalRegistry() {
      var result = fixture.meterRegistry();

      assertThat(result).isSameAs(Metrics.globalRegistry);
    }
  }
}
