/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.config;

import static io.micrometer.core.instrument.Meter.Type.COUNTER;
import static io.micrometer.core.instrument.Meter.Type.GAUGE;
import static io.micrometer.core.instrument.config.MeterFilterReply.DENY;
import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tags;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MetricsConfigUnitTest {

  private final MetricsConfig fixture = new MetricsConfig();

  @ParameterizedTest
  @ValueSource(
    strings = { "snow.white.report.backlog.age", "snow.white.report.timeouts" }
  )
  void acceptsThisServicesOwnMeters(String name) {
    assertThat(
      fixture.snowWhiteMetersOnly().accept(id(name, GAUGE))
    ).isNotEqualTo(DENY);
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "jvm.memory.used",
      "http.server.requests",
      "hikaricp.connections",
      "kafka.consumer.fetch.manager.records.lag",
    }
  )
  void deniesTheMetersActuatorAutoConfigures(String name) {
    assertThat(
      fixture.snowWhiteMetersOnly().accept(id(name, COUNTER))
    ).isEqualTo(DENY);
  }

  @Test
  void deniesANameThatMerelyContainsTheNamespace() {
    assertThat(
      fixture.snowWhiteMetersOnly().accept(id("custom.snow.white.age", GAUGE))
    ).isEqualTo(DENY);
  }

  private static Meter.Id id(String name, Meter.Type type) {
    return new Meter.Id(name, Tags.empty(), null, null, type);
  }
}
