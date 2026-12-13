/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.github.bbortt.snow.white.commons.quality.gate.OpenApiCoverageCriteria.PATH_COVERAGE;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.TestData.defaultApiInformation;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.TestData.defaultApiTest;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.PASSED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer.REPORT_DURATION_TIMER;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer.REPORT_STATUS_TAG;
import static java.math.BigDecimal.ONE;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.commons.event.OpenApiCoverageResponseEvent;
import io.github.bbortt.snow.white.commons.event.dto.OpenApiTestResult;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.AbstractReportCoordinationServiceIT;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.api.client.qualitygateapi.dto.QualityGateConfig;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.QualityGateReport;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportParameter;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.ApiTestRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/**
 * The end-to-end duration over the service's own bean graph: the observation has to survive the
 * transaction boundary {@code updateReportWithOpenApiCoverageResults} opens, which is the proxy
 * this drives rather than reconstructs.
 * <p>
 * The registry this service exports through cannot be read back, so a readable one is added to
 * the composite for the duration of the test. The meters the production code registers then arrive
 * in both.
 */
@Isolated
class ReportDurationTimerIT extends AbstractReportCoordinationServiceIT {

  private static final long TRIGGERED_SECONDS_AGO = 240;

  @Autowired
  private ReportService reportService;

  @Autowired
  private ApiTestRepository apiTestRepository;

  @Autowired
  private QualityGateReportRepository qualityGateReportRepository;

  @Autowired
  private MeterRegistry injectedMeterRegistry;

  @Autowired
  private JsonMapper jsonMapper;

  private final SimpleMeterRegistry readableMeterRegistry =
    new SimpleMeterRegistry();

  @BeforeEach
  void beforeEachSetup() {
    emptyTheBacklog();

    composite().add(readableMeterRegistry);
  }

  @AfterEach
  void afterEachTeardown() {
    composite().remove(readableMeterRegistry);
    readableMeterRegistry.clear();

    emptyTheBacklog();
  }

  void emptyTheBacklog() {
    qualityGateReportRepository.deleteAll();
  }

  /**
   * Measured from the report's own {@code createdAt} - the instant the fan-out carries as
   * {@code initiatedAt} - and so from four minutes ago rather than from this delivery.
   */
  @Test
  @VerifiesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  void observesTheCalculationFromTheInstantItsReportCarries() {
    var calculationId = UUID.randomUUID();
    var qualityGateConfigName = "minimal";

    persistReportTriggeredInThePast(calculationId, qualityGateConfigName);
    registerQualityGateApiStub(qualityGateConfigName);

    reportService.updateReportWithOpenApiCoverageResults(
      calculationId,
      new OpenApiCoverageResponseEvent(
        defaultApiInformation(),
        Set.of(new OpenApiTestResult(PATH_COVERAGE, ONE, Duration.ofMillis(12)))
      )
    );

    var timer = durationsOf(PASSED.name());
    assertThat(timer).isNotNull();
    assertThat(timer.count()).isEqualTo(1);
    assertThat(timer.totalTime(SECONDS)).isBetween(
      (double) TRIGGERED_SECONDS_AGO,
      TRIGGERED_SECONDS_AGO + 30d
    );
  }

  private CompositeMeterRegistry composite() {
    return (CompositeMeterRegistry) injectedMeterRegistry;
  }

  private Timer durationsOf(String reportStatus) {
    return readableMeterRegistry
      .find(REPORT_DURATION_TIMER)
      .tag(REPORT_STATUS_TAG, reportStatus)
      .timer();
  }

  private void persistReportTriggeredInThePast(
    UUID calculationId,
    String qualityGateConfigName
  ) {
    var qualityGateReport = qualityGateReportRepository.saveAndFlush(
      QualityGateReport.builder()
        .calculationId(calculationId)
        .qualityGateConfigName(qualityGateConfigName)
        .reportParameter(
          ReportParameter.builder()
            .calculationId(calculationId)
            .lookbackWindow("1h")
            .build()
        )
        .createdAt(Instant.now().minusSeconds(TRIGGERED_SECONDS_AGO))
        .build()
    );

    apiTestRepository.saveAndFlush(
      defaultApiTest().withQualityGateReport(qualityGateReport)
    );
  }

  private void registerQualityGateApiStub(String qualityGateConfigName) {
    var qualityGateConfig = new QualityGateConfig().name(qualityGateConfigName);
    qualityGateConfig.addOpenApiCoverageCriteriaItem(PATH_COVERAGE.name());

    qualityGateApi.register(
      get("/api/rest/v1/quality-gates/" + qualityGateConfigName).willReturn(
        okJson(jsonMapper.writeValueAsString(qualityGateConfig))
      )
    );
  }
}
