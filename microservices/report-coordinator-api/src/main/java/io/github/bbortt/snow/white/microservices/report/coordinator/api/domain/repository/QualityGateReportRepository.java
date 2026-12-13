/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static org.springframework.data.jpa.repository.EntityGraph.EntityGraphType.LOAD;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.QualityGateReport;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface QualityGateReportRepository
  extends
    JpaRepository<@NonNull QualityGateReport, @NonNull UUID>,
    JpaSpecificationExecutor<@NonNull QualityGateReport>
{
  /**
   * The single-report read, which serves findings alongside the coverage they explain. Both
   * {@code findings} and {@code evidence} are lazy by default - see
   * {@link io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ApiTestFinding} -
   * so the list-shaped reads never drag the grandchild table in; this fetch plan is what makes them
   * present, rather than merely declared, on the one response that promises them.
   * <p>
   * {@code LOAD}, not the default {@code FETCH}: a {@code FETCH} graph treats every attribute it
   * does not name as lazy, which would demote the eagerly declared {@code reportParameter} and
   * {@code apiTests} to proxies and strand the mapping outside the session.
   */
  @RealizesSw(SwTraceables.SW_031_FINDINGS_SERVED_WITH_THE_REPORT)
  @EntityGraph(
    attributePaths = { "apiTests.apiTestResults.findings.evidence" },
    type = LOAD
  )
  Optional<QualityGateReport> findWithFindingsByCalculationId(
    UUID calculationId
  );

  /**
   * The findings without their evidence, for the JUnit export: it names every waived target with
   * the reason it was waived under, which lives on the finding, and renders not one of the traces
   * underneath it.
   * <p>
   * A third fetch plan rather than reuse of {@link #findWithFindingsByCalculationId(UUID)}, because
   * the grandchild table is the expensive half of that one and the only consumer that renders
   * evidence is the drilldown. The two plans differ in exactly that attribute, which is also the
   * only thing either has to be kept in step about.
   */
  @RealizesSw(SwTraceables.SW_017_JUNIT_EXPORT_MIRRORS_THE_GATE_VERDICT)
  @EntityGraph(
    attributePaths = { "apiTests.apiTestResults.findings" },
    type = LOAD
  )
  Optional<QualityGateReport> findWithFindingsWithoutEvidenceByCalculationId(
    UUID calculationId
  );

  /**
   * The stored status code and nothing else, for the read that has to know which shape a report
   * gets before it fetches the report. {@code findById} would answer the same question, but
   * {@code reportParameter}, {@code apiTests} and their results are declared eager, so asking it for
   * one column materializes the whole graph - twice, once for the decision and once for the body.
   * <p>
   * The projection costs the in-progress poll one extra primary-key lookup on an indexed column,
   * which is the side of the trade that loses least: the poll reads the narrow report either way,
   * while the completed read - the drilldown this endpoint exists for - stops loading the graph it
   * is about to load again with its findings.
   */
  @RealizesSw(SwTraceables.SW_031_FINDINGS_SERVED_WITH_THE_REPORT)
  @Query(
    "SELECT r.reportStatus FROM QualityGateReport r WHERE r.calculationId = :calculationId"
  )
  Optional<Short> findReportStatusByCalculationId(
    @Param("calculationId") UUID calculationId
  );

  /**
   * The same projection, locked: the row a delivered result is about to aggregate into, held for
   * the rest of that transaction.
   * <p>
   * What it holds the delivery against is the housekeeper, which may be sweeping this very report.
   * Reading the report unlocked leaves the delivery deciding from a status the sweep has since
   * replaced: it would observe a duration the sweep already observed, and write its own status
   * over the {@code TIMED_OUT} the sweep committed, the aggregation's protection of a terminal
   * status being applied to the status it read rather than to the one in the row.
   */
  @RealizesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  @Lock(PESSIMISTIC_WRITE)
  @Query(
    "SELECT r.reportStatus FROM QualityGateReport r WHERE r.calculationId = :calculationId"
  )
  Optional<Short> lockReportStatusByCalculationId(
    @Param("calculationId") UUID calculationId
  );

  /**
   * The creation instants of the reports the sweep is about to time out, locked for the rest of
   * its transaction.
   * <p>
   * The lock is what makes these the ages of exactly the rows
   * {@link #updateStatusToTimedOutByCreatedAtBefore(Instant, int, Set)} goes on to transition: an
   * unlocked read would let a report reach a terminal status in between, where the update's own
   * status filter skips it while this list still carries its age - recording a calculation that
   * in fact completed as a timed-out one.
   * <p>
   * Ordered so that two sweeps overlapping - the schedule and a manual run - take the same rows in
   * the same order, rather than deadlocking by meeting in the middle. The key breaks the tie
   * between reports created in the same instant, which a batch of them are.
   */
  @RealizesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  @Lock(PESSIMISTIC_WRITE)
  @Query(
    "SELECT r.createdAt FROM QualityGateReport r WHERE r.createdAt < :cutoff AND r.reportStatus IN (:reportStatus) ORDER BY r.createdAt, r.calculationId"
  )
  List<@NonNull Instant> lockCreatedAtOfReportsToTimeOut(
    @Param("cutoff") Instant cutoff,
    @Param("reportStatus") Set<Short> reportStatus
  );

  @RealizesSw(SwTraceables.SW_018_STALE_REPORTS_TIME_OUT_NOT_DELETED)
  @Modifying
  @Query(
    "UPDATE QualityGateReport r SET r.reportStatus = :status WHERE r.createdAt < :cutoff AND r.reportStatus IN (:initialStatus)"
  )
  int updateStatusToTimedOutByCreatedAtBefore(
    @Param("cutoff") Instant cutoff,
    @Param("status") int status,
    @Param("initialStatus") Set<Short> initialStatus
  );

  /**
   * The creation instant of the oldest report not yet in a terminal status, which is the only row
   * the backlog gauge needs: an aggregate the database answers from the first entry of
   * {@code idx_quality_gate_report_unfinished}, rather than a count the gauge would have to walk.
   * <p>
   * Empty when every report is terminal - {@code MIN} over no rows is {@code null}, which is the
   * no-backlog reading rather than a missing one.
   */
  @RealizesSw(SwTraceables.SW_058_FAN_OUT_BACKLOG_MEASURED_BY_AGE)
  @Query(
    "SELECT MIN(r.createdAt) FROM QualityGateReport r WHERE r.reportStatus IN (:reportStatus)"
  )
  Optional<Instant> findOldestCreatedAtByReportStatusIn(
    @Param("reportStatus") Set<Short> reportStatus
  );
}
