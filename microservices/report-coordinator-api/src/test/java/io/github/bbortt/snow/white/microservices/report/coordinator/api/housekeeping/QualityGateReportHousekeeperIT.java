/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.housekeeping;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.PASSED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.TIMED_OUT;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer.REPORT_DURATION_TIMER;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer.REPORT_STATUS_TAG;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.AbstractReportCoordinationServiceIT;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.QualityGateReport;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportParameter;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The sweep against a real schema, which is where the ages it records can be shown to be the ages
 * of exactly the rows it transitioned: the locked read, the bulk update's status filter, and the
 * publication of the observations on commit are all behaviour of the database and the transaction
 * rather than of Micrometer.
 * <p>
 * The housekeeper is constructed here with a readable registry instead of autowired, for the
 * reason {@code ReportBacklogAgeGaugeIT} gives: the registry this service exports through cannot
 * be read back. Its {@code @Transactional} goes with the proxy that is given up in doing so, and
 * the {@code TransactionTemplate} supplies the transaction it would have opened.
 */
@Isolated
class QualityGateReportHousekeeperIT
  extends AbstractReportCoordinationServiceIT
{

  private static final long CUTOFF_SECONDS = 300;

  @Autowired
  private QualityGateReportRepository qualityGateReportRepository;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Autowired
  private PlatformTransactionManager transactionManager;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  private SimpleMeterRegistry meterRegistry;

  private QualityGateReportHousekeeper fixture;

  /**
   * Emptied before as well as after, every integration test in this module sharing one database.
   */
  @BeforeEach
  void beforeEachSetup() {
    emptyTheBacklog();

    meterRegistry = new SimpleMeterRegistry();

    // Its own properties rather than the context's: the cutoff is all the housekeeper reads from
    // them, and the bean is a singleton every other test in this context shares.
    var reportCoordinationServiceProperties =
      new ReportCoordinationServiceProperties();
    reportCoordinationServiceProperties
      .getHousekeepingProperties()
      .setCutoffSeconds(CUTOFF_SECONDS);

    fixture = new QualityGateReportHousekeeper(
      Clock.systemUTC(),
      qualityGateReportRepository,
      reportCoordinationServiceProperties,
      new ReportDurationTimer(Clock.systemUTC(), meterRegistry),
      meterRegistry
    );
  }

  @AfterEach
  void emptyTheBacklog() {
    qualityGateReportRepository.deleteAll();
  }

  @Test
  @VerifiesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  void observesEveryReportItTimedOutAndNoOther() {
    saveReport(NOT_STARTED, Instant.now().minusSeconds(1800));
    saveReport(IN_PROGRESS, Instant.now().minusSeconds(1200));
    // Past the cutoff, but finished: the sweep leaves it alone, and it was observed on linking.
    saveReport(PASSED, Instant.now().minusSeconds(3600));
    // Unfinished, but inside the cutoff: still waiting for its results.
    saveReport(IN_PROGRESS, Instant.now().minusSeconds(60));

    transactionTemplate.executeWithoutResult(_ -> fixture.run());

    var timer = timedOutDurations();
    assertThat(timer).isNotNull();
    assertThat(timer.count()).isEqualTo(2);
    assertThat(timer.totalTime(SECONDS)).isBetween(3000d, 3100d);
  }

  @Test
  @VerifiesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  void observesNothingWhenTheSweepRollsBack() {
    saveReport(NOT_STARTED, Instant.now().minusSeconds(1800));

    transactionTemplate.executeWithoutResult(transactionStatus -> {
      fixture.run();
      transactionStatus.setRollbackOnly();
    });

    assertThat(timedOutDurations()).isNull();
    assertThat(qualityGateReportRepository.findAll())
      .extracting(QualityGateReport::getReportStatus)
      .containsExactly(NOT_STARTED);
  }

  /**
   * The lock itself, rather than the row sets it makes agree: with no second writer, this class
   * would pass the same way if {@code @Lock} were dropped or silently ignored for a projection
   * that selects no entity. A competing update on a swept row has to wait for the sweep, and a
   * {@code lock_timeout} turns that wait into an error this can assert on.
   */
  @Test
  @VerifiesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  void holdsTheRowsItIsAboutToTimeOutAgainstAnotherWriter() {
    var calculationId = saveReport(
      IN_PROGRESS,
      Instant.now().minusSeconds(1800)
    );

    transactionTemplate.executeWithoutResult(_ -> {
      fixture.run();

      assertThatThrownBy(() -> completeInAnotherTransaction(calculationId))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("lock timeout");
    });
  }

  /**
   * Its own transaction, so its own connection: the statements below contend with the sweep's
   * locks rather than joining the transaction that holds them.
   */
  private void completeInAnotherTransaction(UUID calculationId) {
    var requiresNew = new TransactionTemplate(transactionManager);
    requiresNew.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);

    requiresNew.executeWithoutResult(_ -> {
      jdbcTemplate.execute("SET LOCAL lock_timeout = '1s'");
      jdbcTemplate.update(
        "UPDATE quality_gate_report SET report_status = ? WHERE calculation_id = ?",
        PASSED.getVal(),
        calculationId
      );
    });
  }

  private Timer timedOutDurations() {
    return meterRegistry
      .find(REPORT_DURATION_TIMER)
      .tag(REPORT_STATUS_TAG, TIMED_OUT.name())
      .timer();
  }

  private UUID saveReport(ReportStatus reportStatus, Instant createdAt) {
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

    return calculationId;
  }
}
