/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.FINISHED_EXCEPTIONALLY;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.NOT_STARTED;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toSet;
import static org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive;
import static org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive;
import static org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization;

import clew.traceables.clew.ArchTraceables;
import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.RealizesArch;
import clew.traceables.clew.annotation.RealizesSw;
import io.github.bbortt.snow.white.commons.event.OpenApiCoverageResponseEvent;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.api.mapper.ApiTestResultMapper;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ApiTest;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.QualityGateReport;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportParameter;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.ApiTestRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportSpecification;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.exception.QualityGateNotFoundException;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportService {

  private static final String CALCULATION_ID_ATTRIBUTE = "report.calculationId";

  private final QualityGateService qualityGateService;

  private final ApiTestRepository apiTestRepository;
  private final QualityGateReportRepository qualityGateReportRepository;

  private final ApiTestResultMapper apiTestResultMapper;
  private final QualityGateReportApiTestsFilter qualityGateReportApiTestsFilter;
  private final ApiTestResultLinker apiTestResultLinker;
  private final QualityGateStatusCalculator qualityGateStatusCalculator;

  private final QualityGateCalculationRequestDispatcher dispatcher;
  private final ReportDurationTimer reportDurationTimer;

  @WithSpan
  public Optional<QualityGateReport> findReportByCalculationId(
    UUID calculationId
  ) {
    tagCurrentSpanWithCalculationId(calculationId);

    return qualityGateReportRepository.findById(calculationId);
  }

  /**
   * The report's status without the report, for the read that decides between the findings-free and
   * the findings-carrying shape before it pays for either.
   */
  @WithSpan
  @RealizesSw(SwTraceables.SW_031_FINDINGS_SERVED_WITH_THE_REPORT)
  public Optional<ReportStatus> findReportStatusByCalculationId(
    UUID calculationId
  ) {
    tagCurrentSpanWithCalculationId(calculationId);

    return qualityGateReportRepository
      .findReportStatusByCalculationId(calculationId)
      .map(ReportStatus::reportStatus);
  }

  /**
   * The same report as {@link #findReportByCalculationId(UUID)}, with its findings loaded but not
   * their evidence - what the JUnit export needs, which names every waived target with the reason
   * it was waived under and renders none of the traces beneath it.
   * <p>
   * Transactional for the reason given on {@link #findReportWithFindingsByCalculationId(UUID)}:
   * what the boundary protects is hydration, and the report's {@code stackTrace} is a LOB read as
   * the row materializes.
   */
  @WithSpan
  @Transactional(readOnly = true)
  @RealizesSw(SwTraceables.SW_017_JUNIT_EXPORT_MIRRORS_THE_GATE_VERDICT)
  public Optional<QualityGateReport> findReportWithFindingsWithoutEvidenceByCalculationId(
    UUID calculationId
  ) {
    tagCurrentSpanWithCalculationId(calculationId);

    return qualityGateReportRepository.findWithFindingsWithoutEvidenceByCalculationId(
      calculationId
    );
  }

  /**
   * The same report as {@link #findReportByCalculationId(UUID)}, but with its findings and their
   * evidence already loaded. Kept apart from that method on purpose: only the drilldown renders
   * the grandchild table, and paying for it on the write path or on either poll would be a
   * regression nobody asked for.
   * <p>
   * Transactional where {@link #findReportByCalculationId(UUID)} needs not to be: that one is
   * {@code findById}, which {@code SimpleJpaRepository} already runs read-only-transactionally, and
   * a derived query declared on the repository interface gets no such boundary of its own. What the
   * boundary protects is hydration, not the mapping that follows it: the report's
   * {@code stackTrace} is a LOB, read as the row is materialized, and without a transaction the
   * statement's connection is already gone by then.
   */
  @WithSpan
  @Transactional(readOnly = true)
  @RealizesSw(SwTraceables.SW_031_FINDINGS_SERVED_WITH_THE_REPORT)
  public Optional<QualityGateReport> findReportWithFindingsByCalculationId(
    UUID calculationId
  ) {
    tagCurrentSpanWithCalculationId(calculationId);

    return qualityGateReportRepository.findWithFindingsByCalculationId(
      calculationId
    );
  }

  /**
   * The report's row is locked before it is read, for the reason
   * {@link QualityGateReportRepository#lockReportStatusByCalculationId(UUID)} gives: the
   * housekeeper may be sweeping this very report, and a delivery that read it beforehand decides
   * from a status that no longer exists. It serializes the deliveries of one calculation against
   * each other too, which is the same report row they aggregate into.
   */
  @WithSpan
  @Transactional
  public void updateReportWithOpenApiCoverageResults(
    UUID calculationId,
    OpenApiCoverageResponseEvent event
  ) {
    tagCurrentSpanWithCalculationId(calculationId);

    qualityGateReportRepository.lockReportStatusByCalculationId(calculationId);

    var report = findReportByCalculationId(calculationId).orElseGet(() -> {
      logger.warn(
        "Received OpenAPI coverage response for unknown calculation ID: {}",
        calculationId
      );
      return null;
    });

    if (isNull(report)) {
      return;
    }

    if (nonNull(event.errorMessage())) {
      handleExceptionalResponse(report, event);
      return;
    }

    handleSuccessfulResponse(report, event);
  }

  /**
   * The same recording as the error-carrying response takes, for a delivery whose processing threw
   * instead - in a transaction of its own, which is the only place it can happen.
   * {@link #updateReportWithOpenApiCoverageResults(UUID, OpenApiCoverageResponseEvent)} marks the
   * transaction it joins as rollback-only on its way out, so a recording sharing that transaction
   * is written and then discarded, leaving the report to the housekeeping sweep this exists to
   * pre-empt. It also still holds this row's lock until it rolls back, so the recording has to
   * follow that rollback rather than run beside it - the caller must not hold a transaction open
   * across this call.
   * <p>
   * The row is locked again here for the reason it was locked there: between the failed attempt
   * and this one the housekeeper may have swept the report, and the recording must not write its
   * status over a committed {@code TIMED_OUT}.
   */
  @WithSpan
  @Transactional
  @RealizesSw(SwTraceables.SW_019_FINAL_DELIVERY_ATTEMPT_ABSORBS_FAILURE)
  public void recordDeliveryFailure(
    UUID calculationId,
    OpenApiCoverageResponseEvent event
  ) {
    tagCurrentSpanWithCalculationId(calculationId);

    qualityGateReportRepository.lockReportStatusByCalculationId(calculationId);

    findReportByCalculationId(calculationId).ifPresent(report ->
      handleExceptionalResponse(report, event)
    );
  }

  @RealizesSw(SwTraceables.SW_019_FINAL_DELIVERY_ATTEMPT_ABSORBS_FAILURE)
  private void handleExceptionalResponse(
    QualityGateReport report,
    OpenApiCoverageResponseEvent event
  ) {
    var apiTest =
      qualityGateReportApiTestsFilter.findApiTestMatchingApiInformationInQualityGateReport(
        report,
        event.apiInformation()
      );

    apiTest = apiTest
      .withStackTrace(event.errorMessage())
      .withReportStatus(FINISHED_EXCEPTIONALLY);

    apiTestRepository.save(apiTest);

    updateWithStatusUpdate(report);
  }

  private void handleSuccessfulResponse(
    QualityGateReport report,
    OpenApiCoverageResponseEvent event
  ) {
    var qualityGateConfigName = report.getQualityGateConfigName();

    try {
      var qualityGateConfig = qualityGateService.findQualityGateConfigByName(
        qualityGateConfigName
      );

      var apiTest =
        qualityGateReportApiTestsFilter.findApiTestMatchingApiInformationInQualityGateReport(
          report,
          event.apiInformation()
        );

      apiTestResultLinker.addApiTestResultsToApiTest(
        apiTestResultMapper.fromDtos(
          requireNonNull(event.openApiTestResults()),
          apiTest
        ),
        apiTest,
        qualityGateConfig.getOpenApiCoverageCriteria(),
        report.getMinCoveragePercentage()
      );
    } catch (QualityGateNotFoundException e) {
      logger.warn(
        "Cannot find quality-gate config: {}",
        qualityGateConfigName,
        e
      );
      return;
    }

    updateWithStatusUpdate(report);
  }

  @WithSpan
  @Transactional(rollbackFor = QualityGateNotFoundException.class)
  public QualityGateReport initializeQualityGateCalculation(
    String qualityGateConfigName,
    Set<ApiTest> apiTests,
    ReportParameter reportParameter
  ) throws QualityGateNotFoundException {
    var qualityGateConfig = qualityGateService.findQualityGateConfigByName(
      qualityGateConfigName
    );

    var report = persistInitialQualityGateReport(
      qualityGateConfig.getName(),
      qualityGateConfig.getMinCoveragePercentage(),
      apiTests,
      reportParameter
    );

    tagCurrentSpanWithCalculationId(report.getCalculationId());

    dispatchAfterTransactionCommit(report);

    return report;
  }

  private void tagCurrentSpanWithCalculationId(UUID calculationId) {
    Span.current().setAttribute(
      CALCULATION_ID_ATTRIBUTE,
      calculationId.toString()
    );
  }

  /**
   * Kafka is not part of the database transaction, so the calculation requests are sent only once
   * the report they refer to is durable; without an active transaction the dispatch happens
   * inline.
   */
  @RealizesArch(ArchTraceables.ARCH_005_DISPATCH_AFTER_TRANSACTION_COMMIT)
  private void dispatchAfterTransactionCommit(QualityGateReport report) {
    if (isSynchronizationActive() && isActualTransactionActive()) {
      registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            dispatchCalculationRequest(report);
          }
        }
      );

      return;
    }

    dispatchCalculationRequest(report);
  }

  /**
   * The report's own creation instant is what the fan-out carries, not a clock read here: every
   * record of one calculation then names the same instant, and it is the same instant the report
   * serves back.
   */
  private void dispatchCalculationRequest(QualityGateReport report) {
    dispatcher.dispatch(
      report.getCalculationId(),
      report.getCreatedAt(),
      report.getReportParameter(),
      report.getApiTests()
    );
  }

  private QualityGateReport persistInitialQualityGateReport(
    String qualityGateConfigName,
    Integer minCoveragePercentage,
    Set<ApiTest> apiTests,
    ReportParameter reportParameter
  ) {
    var report = QualityGateReport.builder()
      .calculationId(reportParameter.getCalculationId())
      .qualityGateConfigName(qualityGateConfigName)
      .minCoveragePercentage(minCoveragePercentage)
      .reportParameter(reportParameter)
      .build();

    var persistedReport = qualityGateReportRepository.saveAndFlush(report);

    var persistedApiTests = apiTests
      .stream()
      .map(apiTest -> apiTest.withQualityGateReport(persistedReport))
      .map(apiTestRepository::save)
      .collect(toSet());

    apiTestRepository.flush();

    return persistedReport.withApiTests(persistedApiTests);
  }

  /**
   * Linking the last outstanding result is where the end-to-end duration is observed: it is the
   * one transition out of the unfinished pair a report makes. A redelivery that later flips a
   * {@code PASSED} report to {@code FAILED} does not re-enter that pair, and a report the
   * housekeeper already swept to {@code TIMED_OUT} was observed by that sweep - both read as a
   * status that was already finished here, and neither is observed twice.
   * <p>
   * The status is read before the calculator runs because
   * {@link QualityGateReport#withReportStatus(ReportStatus)} writes in place: afterwards there is
   * no instance left holding the status this transaction found.
   */
  @RealizesSw(
    SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
  )
  private void updateWithStatusUpdate(QualityGateReport qualityGateReport) {
    var statusBeforeUpdate = qualityGateReport.getReportStatus();

    var qualityGateReportWithUpdatedStatus =
      qualityGateStatusCalculator.withUpdatedReportStatus(qualityGateReport);

    qualityGateReportRepository.save(qualityGateReportWithUpdatedStatus);

    if (
      isUnfinished(statusBeforeUpdate) &&
      !isUnfinished(qualityGateReportWithUpdatedStatus.getReportStatus())
    ) {
      reportDurationTimer.recordAfterTransactionCommit(
        qualityGateReportWithUpdatedStatus.getCreatedAt(),
        qualityGateReportWithUpdatedStatus.getReportStatus()
      );
    }
  }

  private static boolean isUnfinished(ReportStatus reportStatus) {
    return NOT_STARTED.equals(reportStatus) || IN_PROGRESS.equals(reportStatus);
  }

  @WithSpan
  public QualityGateReport update(QualityGateReport qualityGateReport) {
    tagCurrentSpanWithCalculationId(qualityGateReport.getCalculationId());

    return qualityGateReportRepository.save(qualityGateReport);
  }

  @WithSpan
  public Page<@NonNull QualityGateReport> findAllReports(
    @Nullable String serviceName,
    @Nullable String apiName,
    @Nullable String apiVersion,
    Pageable pageable
  ) {
    return qualityGateReportRepository.findAll(
      QualityGateReportSpecification.from(serviceName, apiName, apiVersion),
      pageable
    );
  }
}
