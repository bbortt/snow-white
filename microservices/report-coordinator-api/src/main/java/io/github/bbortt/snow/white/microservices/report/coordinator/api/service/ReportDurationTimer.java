/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive;
import static org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive;
import static org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;

/**
 * The time a calculation took end to end, from the triggering instant its own report carries to
 * the moment the report reaches a terminal status. No span covers it - the HTTP span that triggers
 * the calculation ends as soon as the report is accepted - which is why this one duration is
 * recorded in code while every other is derived from a span in the collector.
 * <p>
 * An already elapsed value, not a timer wrapped around a processing stage: the start is read from
 * the report rather than from a clock here, so a failure branch cannot leave the measurement
 * unrecorded.
 */
@Component
@RealizesSw(SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT)
public class ReportDurationTimer {

  public static final String REPORT_DURATION_TIMER =
    "snow.white.report.duration";
  public static final String REPORT_STATUS_TAG = "snow.white.report.status";

  private final Clock clock;
  private final MeterRegistry meterRegistry;

  public ReportDurationTimer(Clock clock, MeterRegistry meterRegistry) {
    this.clock = clock;
    this.meterRegistry = meterRegistry;
  }

  /**
   * Published once the surrounding transaction commits, so an observation never outlives the
   * status change it describes; without one, inline.
   * <p>
   * The duration still ends here rather than at that commit. What it measures is the calculation,
   * which is over when its last result is linked, and the commit that follows belongs to this
   * service's own write path - including any wait on a row the housekeeper holds.
   * <p>
   * Clamped at zero because a report created on another replica's clock, ahead of this one, would
   * otherwise measure negative - which Micrometer drops, losing the observation rather than
   * reporting a fast one.
   */
  public void recordAfterTransactionCommit(
    Instant initiatedAt,
    ReportStatus reportStatus
  ) {
    var elapsed = Duration.between(initiatedAt, Instant.now(clock));
    var duration = elapsed.isNegative() ? Duration.ZERO : elapsed;

    publishAfterTransactionCommit(() ->
      Timer.builder(REPORT_DURATION_TIMER)
        .description(
          "Time from a quality gate calculation's triggering instant to its terminal status"
        )
        .tag(REPORT_STATUS_TAG, reportStatus.name())
        .register(meterRegistry)
        .record(duration)
    );
  }

  private static void publishAfterTransactionCommit(Runnable observation) {
    if (isSynchronizationActive() && isActualTransactionActive()) {
      registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            observation.run();
          }
        }
      );

      return;
    }

    observation.run();
  }
}
