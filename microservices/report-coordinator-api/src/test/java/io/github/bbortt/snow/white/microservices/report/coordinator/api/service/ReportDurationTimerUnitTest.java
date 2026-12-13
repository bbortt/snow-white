/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.PASSED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.TIMED_OUT;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer.REPORT_DURATION_TIMER;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer.REPORT_STATUS_TAG;
import static java.time.ZoneOffset.UTC;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization;
import static org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations;
import static org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization;
import static org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;

class ReportDurationTimerUnitTest {

  private static final Instant FIXED_NOW = Instant.parse(
    "2026-03-18T12:00:00Z"
  );

  private SimpleMeterRegistry meterRegistry;

  private ReportDurationTimer fixture;

  @BeforeEach
  void beforeEachSetup() {
    meterRegistry = new SimpleMeterRegistry();

    fixture = new ReportDurationTimer(
      Clock.fixed(FIXED_NOW, UTC),
      meterRegistry
    );
  }

  @Nested
  class RecordAfterTransactionCommitTest {

    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void measuresFromTheTriggeringInstantUnderTheTerminalStatus() {
      fixture.recordAfterTransactionCommit(FIXED_NOW.minusSeconds(90), PASSED);

      var timer = timerFor(PASSED.name());
      assertThat(timer).isNotNull();
      assertThat(timer.count()).isEqualTo(1);
      assertThat(timer.totalTime(SECONDS)).isEqualTo(90d);
    }

    /**
     * The histogram is read per outcome, so a swept report and a passing one may not land in the
     * same series.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void separatesTheOutcomesAndCarriesNoOtherDimension() {
      fixture.recordAfterTransactionCommit(FIXED_NOW.minusSeconds(30), PASSED);
      fixture.recordAfterTransactionCommit(
        FIXED_NOW.minusSeconds(600),
        TIMED_OUT
      );

      assertThat(timerFor(PASSED.name()).totalTime(SECONDS)).isEqualTo(30d);
      assertThat(timerFor(TIMED_OUT.name()).totalTime(SECONDS)).isEqualTo(600d);

      assertThat(timerFor(PASSED.name()).getId().getTags())
        .extracting("key")
        .containsExactly(REPORT_STATUS_TAG);
    }

    /**
     * An observation describes a status change, so it may not outlive one that never committed.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void publishesNothingUntilTheTransactionCommits() {
      initSynchronization();
      setActualTransactionActive(true);

      try {
        fixture.recordAfterTransactionCommit(
          FIXED_NOW.minusSeconds(45),
          PASSED
        );

        assertThat(timerFor(PASSED.name())).isNull();

        getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        assertThat(timerFor(PASSED.name()).totalTime(SECONDS)).isEqualTo(45d);
      } finally {
        setActualTransactionActive(false);
        clearSynchronization();
      }
    }

    /**
     * Micrometer drops a negative recording, which would lose the observation of a report created
     * on a replica whose clock runs ahead of this one rather than report it as a fast calculation.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void recordsZeroForAReportCreatedUnderAClockAhead() {
      fixture.recordAfterTransactionCommit(FIXED_NOW.plusSeconds(30), PASSED);

      var timer = timerFor(PASSED.name());
      assertThat(timer).isNotNull();
      assertThat(timer.count()).isEqualTo(1);
      assertThat(timer.totalTime(SECONDS)).isZero();
    }

    private Timer timerFor(String reportStatus) {
      return meterRegistry
        .find(REPORT_DURATION_TIMER)
        .tag(REPORT_STATUS_TAG, reportStatus)
        .timer();
    }
  }
}
