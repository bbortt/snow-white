/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.api.kafka.listener;

import static io.github.bbortt.snow.white.commons.kafka.OtelPropagators.KAFKA_HEADERS_GETTER;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties.OpenapiCalculationResponse.CONSUMER_GROUP_ID;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties.OpenapiCalculationResponse.DEFAULT_CONSUMER_GROUP_ID;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties.OpenapiCalculationResponse.OPENAPI_CALCULATION_RESPONSE_TOPIC;

import clew.traceables.clew.ArchTraceables;
import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.ConcernsArch;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.commons.event.OpenApiCoverageResponseEvent;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportService;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.exception.TestResultForUnknownApiException;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Headers;
import org.jspecify.annotations.NonNull;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class OpenApiResultListener {

  private final OpenTelemetry openTelemetry;
  private final ReportService reportService;
  private final ReportCoordinationServiceProperties properties;

  /**
   * An unmatchable response is acknowledged rather than retried; any other failure is rethrown for
   * redelivery, and on the final delivery attempt it is first recorded on the report so it reaches
   * a terminal status instead of waiting for the housekeeping timeout.
   * <p>
   * Deliberately not {@code @Transactional}: both of those outcomes need the failed attempt's
   * transaction to be over before they are reached. {@link ReportService} marks a transaction it
   * merely joins as rollback-only on its way out, so one opened here would be doomed by the time
   * either branch below runs - discarding the recording, and turning the acknowledgement into an
   * {@code UnexpectedRollbackException} at this method's own commit, which Kafka sees as the
   * failed delivery that acknowledging exists to avoid. Each {@link ReportService} call brings its
   * own boundary instead.
   */
  @RealizesSw(SwTraceables.SW_019_FINAL_DELIVERY_ATTEMPT_ABSORBS_FAILURE)
  @ConcernsArch(
    ArchTraceables.ARCH_004_PER_API_TEST_FAN_OUT_KEYED_BY_CALCULATION_ID
  )
  @KafkaListener(
    groupId = "${" + CONSUMER_GROUP_ID + ":" + DEFAULT_CONSUMER_GROUP_ID + "}",
    topics = { "${" + OPENAPI_CALCULATION_RESPONSE_TOPIC + "}" }
  )
  public void onOpenApiCoverageResponse(
    ConsumerRecord<
      String,
      OpenApiCoverageResponseEvent
    > openApiCoverageResponseEventConsumerRecord
  ) {
    var extractedContext = extractTraceContextFromIncomingHeaders(
      openApiCoverageResponseEventConsumerRecord.headers()
    );

    var calculationId = UUID.fromString(
      openApiCoverageResponseEventConsumerRecord.key()
    );

    var openApiCoverageResponseEvent =
      openApiCoverageResponseEventConsumerRecord.value();
    // The handling below stays inside this scope: a try-with-resources closes before the catch
    // clauses of its own try, which would leave the recording's span unparented to the trace the
    // incoming record carries.
    try (var _ = extractedContext.makeCurrent()) {
      try {
        reportService.updateReportWithOpenApiCoverageResults(
          calculationId,
          openApiCoverageResponseEvent
        );
      } catch (TestResultForUnknownApiException e) {
        logger.error("Failed to update OpenAPI result '{}'!", calculationId, e);
      } catch (RuntimeException runtimeException) {
        logger.error(
          "Failed to persist OpenAPI result '{}'! Rejecting Kafka message for retry.",
          calculationId,
          runtimeException
        );

        if (
          isLastDeliveryAttempt(
            openApiCoverageResponseEventConsumerRecord.headers()
          )
        ) {
          recordDeliveryFailure(
            calculationId,
            openApiCoverageResponseEvent,
            runtimeException
          );
        }

        throw runtimeException;
      }
    }
  }

  /**
   * The recording is best-effort: it is reached while already handling a failure, and its own
   * failure must not replace the one being propagated - that is the cause the error handler
   * reports, and the only record of why the delivery was rejected.
   */
  private void recordDeliveryFailure(
    UUID calculationId,
    OpenApiCoverageResponseEvent event,
    RuntimeException cause
  ) {
    try {
      reportService.recordDeliveryFailure(
        calculationId,
        event.withErrorMessage(cause.getMessage())
      );
    } catch (RuntimeException recordingException) {
      logger.error(
        "Failed to record the final delivery failure of '{}'! The report is left to the housekeeping sweep.",
        calculationId,
        recordingException
      );
    }
  }

  private boolean isLastDeliveryAttempt(Headers headers) {
    var header = headers.lastHeader(KafkaHeaders.DELIVERY_ATTEMPT);
    int attempt = header != null ? ByteBuffer.wrap(header.value()).getInt() : 1;
    int maxAttempts =
      Math.max(
        Optional.ofNullable(
          properties.getOpenapiCalculationResponse().getMaxRetries()
        ).orElse(2),
        0
      ) + 1;
    return attempt >= maxAttempts;
  }

  private @NonNull Context extractTraceContextFromIncomingHeaders(
    Headers nativeHeaders
  ) {
    return openTelemetry
      .getPropagators()
      .getTextMapPropagator()
      .extract(Context.current(), nativeHeaders, KAFKA_HEADERS_GETTER);
  }
}
