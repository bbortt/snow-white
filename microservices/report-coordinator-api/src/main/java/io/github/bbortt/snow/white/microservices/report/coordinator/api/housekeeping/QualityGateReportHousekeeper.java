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

  private final Clock clock;
  private final QualityGateReportRepository qualityGateReportRepository;
  private final ReportCoordinationServiceProperties reportCoordinationServiceProperties;
  private final Counter timeouts;

  public QualityGateReportHousekeeper(
    Clock clock,
    QualityGateReportRepository qualityGateReportRepository,
    ReportCoordinationServiceProperties reportCoordinationServiceProperties,
    MeterRegistry meterRegistry
  ) {
    this.clock = clock;
    this.qualityGateReportRepository = qualityGateReportRepository;
    this.reportCoordinationServiceProperties =
      reportCoordinationServiceProperties;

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
   */
  @RealizesSw({
    SwTraceables.SW_018_STALE_REPORTS_TIME_OUT_NOT_DELETED,
    SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE,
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

    int updated =
      qualityGateReportRepository.updateStatusToTimedOutByCreatedAtBefore(
        cutoff,
        TIMED_OUT.getVal(),
        Set.of(NOT_STARTED.getVal(), IN_PROGRESS.getVal())
      );

    logger.info("Timed out {} stale QualityGate report(s)", updated);

    timeouts.increment(updated);
  }
}
