/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.api.sync.job.config;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesSw;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Hands out the global registry rather than a registry of this module's own.
 * <p>
 * The OpenTelemetry agent's Micrometer bridge reads {@code Metrics.globalRegistry} and nothing
 * else, so a private registry would hold meters that move correctly and are never exported. The
 * bridge is off by default - every deployment of this job sets
 * {@code OTEL_INSTRUMENTATION_MICROMETER_ENABLED=true} - and this module carries no actuator, so
 * the global registry holds the sync counter alone and nothing the agent already emits is
 * duplicated.
 * <p>
 * This module has no {@code MeterRegistry} auto-configuration to defer to: it carries neither
 * {@code spring-boot-starter-actuator} nor the OpenTelemetry Spring Boot starter.
 */
@Configuration
@RealizesSw(SwTraceables.SW_057_SYNC_CYCLE_COUNTS_BY_LOAD_STATUS)
public class MetricsConfig {

  /**
   * {@code destroyMethod} is emptied on purpose. Spring infers a {@code close()} on an
   * {@code AutoCloseable} bean, and {@code MeterRegistry} declares one - so the context shutdown
   * would close a JVM-global singleton this module merely borrows, taking its child registries
   * with it. A closed registry hands out noop meters and cannot be reopened, which is the one
   * failure this job cannot survive: its whole export happens during the shutdown it would be
   * closed by.
   */
  @Bean(destroyMethod = "")
  public MeterRegistry meterRegistry() {
    return Metrics.globalRegistry;
  }
}
