/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.service.ReportBacklogAgeGauge.BACKLOG_AGE_GAUGE;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith({ MockitoExtension.class })
class ReportBacklogAgeGaugeUnitTest {

  private static final Instant FIXED_NOW = Instant.parse(
    "2026-03-18T12:00:00Z"
  );

  @Mock
  private QualityGateReportRepository qualityGateReportRepositoryMock;

  private SimpleMeterRegistry meterRegistry;

  private ReportBacklogAgeGauge fixture;

  @BeforeEach
  void beforeEachSetup() {
    meterRegistry = new SimpleMeterRegistry();

    fixture = new ReportBacklogAgeGauge(
      Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
      qualityGateReportRepositoryMock,
      meterRegistry
    );
  }

  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void readsTheAgeOfTheOldestUnfinishedReport() {
    when(
      qualityGateReportRepositoryMock.findOldestCreatedAtByReportStatusIn(
        Set.of(NOT_STARTED.getVal(), IN_PROGRESS.getVal())
      )
    ).thenReturn(of(Instant.parse("2026-03-18T11:57:30Z")));

    var gauge = meterRegistry.find(BACKLOG_AGE_GAUGE).gauge();

    assertThat(gauge).isNotNull();
    assertThat(gauge.value()).isEqualTo(150d);
    assertThat(gauge.getId().getBaseUnit()).isEqualTo("s");
    assertThat(gauge.getId().getTags()).isEmpty();
  }

  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void readsZeroWithoutAnUnfinishedReport() {
    when(
      qualityGateReportRepositoryMock.findOldestCreatedAtByReportStatusIn(
        Set.of(NOT_STARTED.getVal(), IN_PROGRESS.getVal())
      )
    ).thenReturn(empty());

    assertThat(fixture.backlogAgeSeconds()).isZero();
  }

  @Test
  @VerifiesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  void readsZeroRatherThanANegativeAgeUnderAClockThatRanBackwards() {
    when(
      qualityGateReportRepositoryMock.findOldestCreatedAtByReportStatusIn(
        Set.of(NOT_STARTED.getVal(), IN_PROGRESS.getVal())
      )
    ).thenReturn(of(FIXED_NOW.plusSeconds(30)));

    assertThat(fixture.backlogAgeSeconds()).isZero();
  }
}
