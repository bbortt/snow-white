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
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class QualityGateReportHousekeeper implements HousekeepingJob {

  static final String TIMEOUTS_COUNTER = "snow.white.report.timeouts";

  private final Clock clock;
  private final QualityGateReportRepository qualityGateReportRepository;
  private final ReportCoordinationServiceProperties reportCoordinationServiceProperties;
  private final MeterRegistry meterRegistry;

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

    meterRegistry.counter(TIMEOUTS_COUNTER).increment(updated);
  }
}
