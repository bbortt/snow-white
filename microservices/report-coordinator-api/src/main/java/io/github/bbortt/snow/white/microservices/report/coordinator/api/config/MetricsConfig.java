/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.config;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MetricsConfig {

  static final String METRIC_NAMESPACE = "snow.white.";

  /**
   * The OpenTelemetry starter's Micrometer bridge is registry-wide: switching it on hands every
   * meter the registry holds to OTLP, including the JVM, connection pool, web and Kafka meters
   * actuator auto-configures. This narrows it to the metrics this service is the publisher of.
   * <p>
   * Nothing observable is lost. The starter's own runtime-telemetry instrumentation already emits
   * JVM metrics, in both the JVM and the native image, and under the OpenTelemetry names - which
   * the bridged Micrometer meters would collide with rather than complement, carrying the same
   * metric name with a different attribute set. No endpoint reads this registry either: the
   * management surface exposes no metrics endpoint.
   */
  @Bean
  public MeterFilter snowWhiteMetersOnly() {
    return MeterFilter.denyUnless(MetricsConfig::isSnowWhiteMeter);
  }

  private static boolean isSnowWhiteMeter(Meter.Id id) {
    return id.getName().startsWith(METRIC_NAMESPACE);
  }
}
