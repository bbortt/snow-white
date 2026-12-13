/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static java.lang.Math.max;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The age of the oldest report the fan-out has not finished, as a gauge rather than a count of
 * open reports: a busy deployment and a stuck one show the same number of open reports, while on a
 * stuck one the oldest member keeps ageing - up to the housekeeping cutoff, past which the sweep
 * takes that report out of this population and
 * {@link io.github.bbortt.snow.white.microservices.report.coordinator.api.housekeeping.QualityGateReportHousekeeper}'s
 * counter reports it instead. The two are read together, and the cutoff is the threshold this
 * gauge is read against.
 * <p>
 * Registered in the constructor so the series exists from startup, reading zero on an idle
 * deployment rather than appearing the first time something is slow.
 */
@Component
@RealizesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
public class ReportBacklogAgeGauge {

  static final String BACKLOG_AGE_GAUGE = "snow.white.report.backlog.age";

  private static final Set<Short> UNFINISHED_STATUSES = Set.of(
    NOT_STARTED.getVal(),
    IN_PROGRESS.getVal()
  );

  private final Clock clock;
  private final QualityGateReportRepository qualityGateReportRepository;

  public ReportBacklogAgeGauge(
    Clock clock,
    QualityGateReportRepository qualityGateReportRepository,
    MeterRegistry meterRegistry
  ) {
    this.clock = clock;
    this.qualityGateReportRepository = qualityGateReportRepository;

    // A registry holds the measured object weakly, and a gauge whose object was collected reports
    // NaN. Spring keeps this singleton either way; the strong reference is what makes that true of
    // an instance constructed outside a context too, which is how the tests drive it.
    Gauge.builder(
      BACKLOG_AGE_GAUGE,
      this,
      ReportBacklogAgeGauge::backlogAgeSeconds
    )
      .description(
        "Age of the oldest quality gate report the fan-out has not finished"
      )
      .baseUnit("s")
      .strongReference(true)
      .register(meterRegistry);
  }

  /**
   * Read on scrape rather than cached, so the value cannot go stale between two sweeps: the query
   * is an indexed aggregate over one column.
   * <p>
   * Clamped at zero because a report created under a clock ahead of this one would otherwise
   * report a negative age, which reads as "no backlog" on every dashboard and alert.
   */
  double backlogAgeSeconds() {
    return qualityGateReportRepository
      .findOldestCreatedAtByReportStatusIn(UNFINISHED_STATUSES)
      .map(
        oldestCreatedAt ->
          (double) max(
            0L,
            Duration.between(oldestCreatedAt, Instant.now(clock)).toSeconds()
          )
      )
      .orElse(0d);
  }
}
