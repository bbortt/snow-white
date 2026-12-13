/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.housekeeping;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.TIMED_OUT;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportDurationTimer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
public class QualityGateReportHousekeeper implements HousekeepingJob {

  static final String TIMEOUTS_COUNTER = "snow.white.report.timeouts";

  private static final Set<Short> UNFINISHED_STATUSES = Set.of(
    NOT_STARTED.getVal(),
    IN_PROGRESS.getVal()
  );

  private final Clock clock;
  private final QualityGateReportRepository qualityGateReportRepository;
  private final ReportCoordinationServiceProperties reportCoordinationServiceProperties;
  private final ReportDurationTimer reportDurationTimer;
  private final Counter timeouts;

  public QualityGateReportHousekeeper(
    Clock clock,
    QualityGateReportRepository qualityGateReportRepository,
    ReportCoordinationServiceProperties reportCoordinationServiceProperties,
    ReportDurationTimer reportDurationTimer,
    MeterRegistry meterRegistry
  ) {
    this.clock = clock;
    this.qualityGateReportRepository = qualityGateReportRepository;
    this.reportCoordinationServiceProperties =
      reportCoordinationServiceProperties;
    this.reportDurationTimer = reportDurationTimer;

    // Registered here rather than resolved per run, so the series exists from startup: the
    // housekeeping schedule is off unless a deployment sets it, and a counter that appears only
    // once something has timed out leaves a dashboard with no data to show in the ordinary case.
    this.timeouts = Counter.builder(TIMEOUTS_COUNTER)
      .description("Quality gate reports housekeeping gave up on")
      .baseUnit("{report}")
      .register(meterRegistry);
  }

  @Override
  /**
   * A report stuck in {@code NOT_STARTED} or {@code IN_PROGRESS} past the cutoff is transitioned
   * to {@code TIMED_OUT} and kept — nothing is deleted.
   * <p>
   * The counter takes the same number this already logs, this method being the single writer of
   * the transition: observing the status change anywhere else would have to distinguish a sweep
   * from an ordinary completion.
   * <p>
   * The sweep is also where the end-to-end duration of a calculation that never finished is
   * observed, so the slowest outcomes are measured rather than censored. It reads the ages under
   * a lock first because the bulk update reports how many rows it transitioned and not which.
   * <p>
   * That read is as unbounded as the update it accompanies: a first run against a long-neglected
   * backlog holds every stale row, and carries one observation per row. Batching it would mean
   * giving up the single statement both halves agree on, so the bound to watch is the schedule
   * being left off rather than the size of one run.
   */
  @RealizesSw({
    SwTraceables.SW_018_STALE_REPORTS_TIME_OUT_NOT_DELETED,
    SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE,
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT,
  })
  @Transactional
  public void run() {
    var cutoff = Instant.now(clock).minusSeconds(
      reportCoordinationServiceProperties
        .getHousekeepingProperties()
        .getCutoffSeconds()
    );
    logger.debug(
      "Timing out stale QualityGate reports created before {}",
      cutoff
    );

    var timedOutCreatedAt =
      qualityGateReportRepository.lockCreatedAtOfReportsToTimeOut(
        cutoff,
        UNFINISHED_STATUSES
      );

    int updated =
      qualityGateReportRepository.updateStatusToTimedOutByCreatedAtBefore(
        cutoff,
        TIMED_OUT.getVal(),
        UNFINISHED_STATUSES
      );

    logger.info("Timed out {} stale QualityGate report(s)", updated);

    timeouts.increment(updated);

    timedOutCreatedAt.forEach(createdAt ->
      reportDurationTimer.recordAfterTransactionCommit(createdAt, TIMED_OUT)
    );
  }
}
