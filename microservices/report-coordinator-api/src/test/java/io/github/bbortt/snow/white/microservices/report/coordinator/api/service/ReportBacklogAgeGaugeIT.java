/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.FINISHED_EXCEPTIONALLY;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.PASSED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportBacklogAgeGauge.BACKLOG_AGE_GAUGE;
import static org.assertj.core.api.Assertions.assertThat;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.AbstractReportCoordinationServiceIT;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.QualityGateReport;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportParameter;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.instrumentation.micrometer.v1_5.OpenTelemetryMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The gauge over a real schema: the aggregate it reads is the one part a unit test cannot check,
 * because the status filter and the {@code MIN} over no rows are the database's behaviour rather
 * than Micrometer's.
 * <p>
 * Registered on a {@code SimpleMeterRegistry} of this test's own rather than read off the injected
 * one: the registry this service exports through is write-only - an OpenTelemetry-backed gauge
 * cannot be read back and answers {@code NaN} - so the production registry can prove a meter was
 * registered but never what it reports.
 */
@Isolated
class ReportBacklogAgeGaugeIT extends AbstractReportCoordinationServiceIT {

  @Autowired
  private QualityGateReportRepository qualityGateReportRepository;

  @Autowired
  private MeterRegistry injectedMeterRegistry;

  private MeterRegistry meterRegistry;

  /**
   * The backlog is emptied here as well as afterwards, every integration test in this module
   * sharing one database: the first test of this class would otherwise read whichever rows the
   * previous class left behind.
   */
  @BeforeEach
  void beforeEachSetup() {
    emptyTheBacklog();

    meterRegistry = new SimpleMeterRegistry();

    // Discarded on purpose: the gauge it registers holds it, by the strong reference that
    // registration asks for, so the registry below is the only handle the assertions need.
    new ReportBacklogAgeGauge(
      Clock.systemUTC(),
      qualityGateReportRepository,
      meterRegistry
    );
  }

  @AfterEach
  void emptyTheBacklog() {
    qualityGateReportRepository.deleteAll();
  }

  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void readsTheAgeOfTheOldestUnfinishedReport() {
    saveReport(NOT_STARTED, Instant.now().minusSeconds(300));
    saveReport(IN_PROGRESS, Instant.now().minusSeconds(100));

    assertThat(backlogAge()).isBetween(300d, 330d);
  }

  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void leavesTerminalReportsOutOfTheBacklog() {
    saveReport(PASSED, Instant.now().minusSeconds(900));
    saveReport(FINISHED_EXCEPTIONALLY, Instant.now().minusSeconds(600));
    saveReport(IN_PROGRESS, Instant.now().minusSeconds(60));

    assertThat(backlogAge()).isBetween(60d, 90d);
  }

  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void readsZeroOnceEveryReportIsTerminal() {
    saveReport(PASSED, Instant.now().minusSeconds(900));

    assertThat(backlogAge()).isZero();
  }

  /**
   * The flag that makes every meter in this module reach a backend. Nothing else in the module
   * fails when it is off: the meters register, move, and are dropped by a registry that exports
   * nowhere.
   */
  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void registersTheOpenTelemetryBridgeItExportsThrough() {
    assertThat(
      childRegistriesOf(injectedMeterRegistry)
    ).hasAtLeastOneElementOfType(OpenTelemetryMeterRegistry.class);
  }

  private static Stream<MeterRegistry> childRegistriesOf(
    MeterRegistry meterRegistry
  ) {
    return meterRegistry instanceof CompositeMeterRegistry composite
      ? composite
          .getRegistries()
          .stream()
          .flatMap(ReportBacklogAgeGaugeIT::childRegistriesOf)
      : Stream.of(meterRegistry);
  }

  private double backlogAge() {
    var gauge = meterRegistry.find(BACKLOG_AGE_GAUGE).gauge();
    assertThat(gauge).isNotNull();
    return gauge.value();
  }

  private void saveReport(ReportStatus reportStatus, Instant createdAt) {
    var calculationId = UUID.randomUUID();

    qualityGateReportRepository.saveAndFlush(
      QualityGateReport.builder()
        .calculationId(calculationId)
        .reportParameter(
          ReportParameter.builder().calculationId(calculationId).build()
        )
        .qualityGateConfigName("qualityGateConfigName")
        .reportStatus(reportStatus.getVal())
        .createdAt(createdAt)
        .build()
    );
  }
}
