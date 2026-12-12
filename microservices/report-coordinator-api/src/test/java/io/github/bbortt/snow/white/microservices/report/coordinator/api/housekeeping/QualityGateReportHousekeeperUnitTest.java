/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.housekeeping;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.TIMED_OUT;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.housekeeping.QualityGateReportHousekeeper.TIMEOUTS_COUNTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.config.ReportCoordinationServiceProperties;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith({ MockitoExtension.class })
class QualityGateReportHousekeeperUnitTest {

  private static final Instant FIXED_NOW = Instant.parse(
    "2026-03-18T12:00:00Z"
  );

  @Mock
  private Clock clockMock;

  @Mock
  private QualityGateReportRepository qualityGateReportRepositoryMock;

  private ReportCoordinationServiceProperties reportCoordinationServiceProperties;

  private SimpleMeterRegistry meterRegistry;

  private QualityGateReportHousekeeper fixture;

  @BeforeEach
  void beforeEachSetup() {
    reportCoordinationServiceProperties =
      new ReportCoordinationServiceProperties();
    meterRegistry = new SimpleMeterRegistry();

    fixture = new QualityGateReportHousekeeper(
      clockMock,
      qualityGateReportRepositoryMock,
      reportCoordinationServiceProperties,
      meterRegistry
    );
  }

  @Nested
  class RunTest {

    @BeforeEach
    void beforeEachSetup() {
      when(clockMock.instant()).thenReturn(FIXED_NOW);
    }

    @Test
    @VerifiesSw(SwTraceables.SW_018_STALE_REPORTS_TIME_OUT_NOT_DELETED)
    void timesOutReportsCreatedMoreThanFiveMinutesAgo_byDefault() {
      fixture.run();

      verify(
        qualityGateReportRepositoryMock
      ).updateStatusToTimedOutByCreatedAtBefore(
        Instant.parse("2026-03-18T11:55:00Z"),
        TIMED_OUT.getVal(),
        Set.of(NOT_STARTED.getVal(), IN_PROGRESS.getVal())
      );
    }

    @Test
    @VerifiesSw(SwTraceables.SW_018_STALE_REPORTS_TIME_OUT_NOT_DELETED)
    void timesOutReportsCreatedMoreThanTenMinutesAgo() {
      reportCoordinationServiceProperties
        .getHousekeepingProperties()
        .setCutoffSeconds(600L);

      fixture.run();

      verify(
        qualityGateReportRepositoryMock
      ).updateStatusToTimedOutByCreatedAtBefore(
        Instant.parse("2026-03-18T11:50:00Z"),
        TIMED_OUT.getVal(),
        Set.of(NOT_STARTED.getVal(), IN_PROGRESS.getVal())
      );
    }

    @Test
    @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
    void countsTheReportsItSwept() {
      when(
        qualityGateReportRepositoryMock.updateStatusToTimedOutByCreatedAtBefore(
          any(),
          anyInt(),
          any()
        )
      ).thenReturn(3);

      fixture.run();

      var counter = meterRegistry.find(TIMEOUTS_COUNTER).counter();
      assertThat(counter).isNotNull();
      assertThat(counter.count()).isEqualTo(3d);
      assertThat(counter.getId().getTags()).isEmpty();
    }

    @Test
    @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
    void countsNothingOnARunThatSweepsNothing() {
      fixture.run();

      var counter = meterRegistry.find(TIMEOUTS_COUNTER).counter();
      assertThat(counter).isNotNull();
      assertThat(counter.count()).isZero();
    }
  }
}
