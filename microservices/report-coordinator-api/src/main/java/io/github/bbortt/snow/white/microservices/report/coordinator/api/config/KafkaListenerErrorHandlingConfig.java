/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.config;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.exception.TestResultForUnknownApiException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@RequiredArgsConstructor
public class KafkaListenerErrorHandlingConfig {

  private final ReportCoordinationServiceProperties properties;

  /**
   * Spring Kafka omits {@link org.springframework.kafka.support.KafkaHeaders#DELIVERY_ATTEMPT}
   * unless a container asks for it, and Spring Boot exposes no property for it. Without it every
   * delivery looks like the first, so the final attempt is never recognised and the failure it
   * carries is never recorded.
   * <p>
   * The generics are the ones Boot's auto-configuration injects; a narrower pair is not picked up.
   */
  @Bean
  @RealizesSw(SwTraceables.SW_019_FINAL_DELIVERY_ATTEMPT_ABSORBS_FAILURE)
  public ContainerCustomizer<
    Object,
    Object,
    ConcurrentMessageListenerContainer<Object, Object>
  > deliveryAttemptHeaderCustomizer() {
    return container ->
      container.getContainerProperties().setDeliveryAttemptHeader(true);
  }

  @Bean
  public DefaultErrorHandler defaultErrorHandler() {
    var maxRetries = Math.max(
      Optional.ofNullable(
        properties.getOpenapiCalculationResponse().getMaxRetries()
      ).orElse(2),
      0
    );

    var errorHandler = new DefaultErrorHandler(
      new FixedBackOff(
        Optional.ofNullable(
          properties.getOpenapiCalculationResponse().getBackOffRetryMs()
        ).orElse(5_000L),
        maxRetries
      )
    );

    // Do not retry poison messages that can never be mapped to a known report.
    errorHandler.addNotRetryableExceptions(
      TestResultForUnknownApiException.class
    );

    return errorHandler;
  }
}
