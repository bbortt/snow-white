/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.report.coordinator.api.service;

import static io.github.bbortt.snow.white.commons.quality.gate.ApiType.OPENAPI;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.TestData.defaultApiTest;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.TestData.minimalQualityGateReport;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.FAILED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.FINISHED_EXCEPTIONALLY;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.IN_PROGRESS;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.PASSED;
import static io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus.TIMED_OUT;
import static java.util.Collections.emptySet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentCaptor.captor;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization;
import static org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations;
import static org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization;
import static org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive;

import clew.traceables.clew.ArchTraceables;
import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesArch;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.commons.event.OpenApiCoverageResponseEvent;
import io.github.bbortt.snow.white.commons.event.dto.ApiInformation;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.api.mapper.ApiTestResultMapper;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ApiTest;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ApiTestResult;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.QualityGateReport;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportParameter;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.model.ReportStatus;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.ApiTestRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.domain.repository.QualityGateReportRepository;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.dto.QualityGateConfig;
import io.github.bbortt.snow.white.microservices.report.coordinator.api.service.exception.QualityGateNotFoundException;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.transaction.support.TransactionSynchronization;

@ExtendWith({ MockitoExtension.class })
class ReportServiceUnitTest {

  @RegisterExtension
  static final OpenTelemetryExtension otelTesting =
    OpenTelemetryExtension.create();

  @Mock
  private QualityGateService qualityGateServiceMock;

  @Mock
  private ApiTestRepository apiTestRepositoryMock;

  @Mock
  private QualityGateReportRepository qualityGateReportRepositoryMock;

  @Mock
  private ApiTestResultMapper apiTestResultMapperMock;

  @Mock
  private QualityGateReportApiTestsFilter qualityGateReportApiTestsFilterMock;

  @Mock
  private ApiTestResultLinker apiTestResultLinkerMock;

  @Mock
  private QualityGateStatusCalculator qualityGateStatusCalculatorMock;

  @Mock
  private QualityGateCalculationRequestDispatcher dispatcherMock;

  @Mock
  private ReportDurationTimer reportDurationTimerMock;

  @InjectMocks
  private ReportService fixture;

  @Nested
  class FindReportByCalculationIdTest {

    @Test
    void shouldReturnQualityGateReportById() {
      var calculationId = UUID.fromString(
        "85b5b089-9fe0-46c2-9fa4-e7eaaf33e0d3"
      );
      var qualityGateReport = new QualityGateReport();

      doReturn(Optional.of(qualityGateReport))
        .when(qualityGateReportRepositoryMock)
        .findById(calculationId);

      var span = otelTesting
        .getOpenTelemetry()
        .getTracer(getClass().getSimpleName())
        .spanBuilder("shouldReturnQualityGateReportById")
        .startSpan();

      Optional<QualityGateReport> result;
      try (var _ = span.makeCurrent()) {
        result = fixture.findReportByCalculationId(calculationId);
      } finally {
        span.end();
      }

      assertThat(result).isPresent().get().isEqualTo(qualityGateReport);

      assertThat(otelTesting.getSpans())
        .hasSize(1)
        .first()
        .satisfies(spanData ->
          assertThat(
            spanData
              .getAttributes()
              .get(AttributeKey.stringKey("report.calculationId"))
          ).isEqualTo(calculationId.toString())
        );
    }
  }

  @Nested
  class UpdateReportWithOpenApiCoverageResultsTest {

    private static final UUID CALCULATION_ID = UUID.fromString(
      "9f679723-a328-47c6-b24e-e16894c675f1"
    );
    private static final String QUALITY_GATE_CONFIG_NAME = "test-config";

    @Test
    void shouldUpdateReport_whenReportAndQualityGateConfigExist() throws QualityGateNotFoundException {
      var originalReport = QualityGateReport.builder()
        .calculationId(CALCULATION_ID)
        .qualityGateConfigName(QUALITY_GATE_CONFIG_NAME)
        .minCoveragePercentage(80)
        .reportStatus(IN_PROGRESS.getVal())
        .reportParameter(mock(ReportParameter.class))
        .build();

      doReturn(Optional.of(originalReport))
        .when(qualityGateReportRepositoryMock)
        .findById(CALCULATION_ID);

      // The gate has been tightened to 100% since this report was triggered; the
      // criteria set is still read live, the threshold is not.
      var qualityGateConfig = new QualityGateConfig(
        QUALITY_GATE_CONFIG_NAME,
        Set.of("PATH_COVERAGE"),
        100
      );
      doReturn(qualityGateConfig)
        .when(qualityGateServiceMock)
        .findQualityGateConfigByName(QUALITY_GATE_CONFIG_NAME);

      var apiInformation = mock(ApiInformation.class);
      var apiTest = mock(ApiTest.class);

      doReturn(apiTest)
        .when(qualityGateReportApiTestsFilterMock)
        .findApiTestMatchingApiInformationInQualityGateReport(
          originalReport,
          apiInformation
        );

      var event = new OpenApiCoverageResponseEvent(apiInformation, emptySet());

      Set<ApiTestResult> mappedResults = Set.of(mock(ApiTestResult.class));
      doReturn(mappedResults)
        .when(apiTestResultMapperMock)
        .fromDtos(emptySet(), apiTest);

      var qualityGateReportWithUpdatedStatus = mock(QualityGateReport.class);
      doReturn(qualityGateReportWithUpdatedStatus)
        .when(qualityGateStatusCalculatorMock)
        .withUpdatedReportStatus(originalReport);

      var span = otelTesting
        .getOpenTelemetry()
        .getTracer(getClass().getSimpleName())
        .spanBuilder("shouldUpdateReport_whenReportAndQualityGateConfigExist")
        .startSpan();

      try (var _ = span.makeCurrent()) {
        fixture.updateReportWithOpenApiCoverageResults(CALCULATION_ID, event);
      } finally {
        span.end();
      }

      assertThat(otelTesting.getSpans())
        .hasSize(1)
        .first()
        .satisfies(spanData ->
          assertThat(
            spanData
              .getAttributes()
              .get(AttributeKey.stringKey("report.calculationId"))
          ).isEqualTo(CALCULATION_ID.toString())
        );

      verify(
        qualityGateReportApiTestsFilterMock
      ).findApiTestMatchingApiInformationInQualityGateReport(
        originalReport,
        apiInformation
      );
      verify(qualityGateServiceMock).findQualityGateConfigByName(
        QUALITY_GATE_CONFIG_NAME
      );
      verify(apiTestResultMapperMock).fromDtos(emptySet(), apiTest);
      verify(apiTestResultLinkerMock).addApiTestResultsToApiTest(
        mappedResults,
        apiTest,
        qualityGateConfig.getOpenApiCoverageCriteria(),
        originalReport.getMinCoveragePercentage()
      );
      verify(qualityGateStatusCalculatorMock).withUpdatedReportStatus(
        originalReport
      );
      verify(qualityGateReportRepositoryMock).save(
        qualityGateReportWithUpdatedStatus
      );
    }

    @Test
    void shouldLogWarningAndReturn_whenReportDoesNotExist() {
      var event = new OpenApiCoverageResponseEvent(
        mock(ApiInformation.class),
        emptySet()
      );

      doReturn(Optional.empty())
        .when(qualityGateReportRepositoryMock)
        .findById(CALCULATION_ID);

      fixture.updateReportWithOpenApiCoverageResults(CALCULATION_ID, event);

      verifyNoInteractions(qualityGateReportApiTestsFilterMock);
      verifyNoInteractions(qualityGateServiceMock);
      verifyNoInteractions(apiTestResultMapperMock);
      verifyNoInteractions(apiTestResultLinkerMock);
      verifyNoInteractions(qualityGateStatusCalculatorMock);
      verify(qualityGateReportRepositoryMock, never()).save(any());
    }

    @Test
    void shouldMarkReportAsFinishedExceptionally_whenEventCarriesException() {
      var originalReport = QualityGateReport.builder()
        .calculationId(CALCULATION_ID)
        .qualityGateConfigName(QUALITY_GATE_CONFIG_NAME)
        .reportParameter(mock())
        .reportStatus(IN_PROGRESS.getVal())
        .build();

      doReturn(Optional.of(originalReport))
        .when(qualityGateReportRepositoryMock)
        .findById(CALCULATION_ID);

      var apiInformation = mock(ApiInformation.class);
      var apiTest = mock(ApiTest.class);

      doReturn(apiTest)
        .when(qualityGateReportApiTestsFilterMock)
        .findApiTestMatchingApiInformationInQualityGateReport(
          originalReport,
          apiInformation
        );

      var errorMessage = "upstream failure";
      doReturn(apiTest).when(apiTest).withStackTrace(errorMessage);
      doReturn(apiTest).when(apiTest).withReportStatus(FINISHED_EXCEPTIONALLY);

      QualityGateReport qualityGateReportWithUpdatedStatus = mock(
        QualityGateReport.class
      );
      doReturn(qualityGateReportWithUpdatedStatus)
        .when(qualityGateStatusCalculatorMock)
        .withUpdatedReportStatus(any(QualityGateReport.class));

      var event = new OpenApiCoverageResponseEvent(
        apiInformation,
        errorMessage
      );

      fixture.updateReportWithOpenApiCoverageResults(CALCULATION_ID, event);

      verifyNoInteractions(qualityGateServiceMock);
      verifyNoInteractions(apiTestResultMapperMock);
      verifyNoInteractions(apiTestResultLinkerMock);

      verify(apiTestRepositoryMock).save(apiTest);

      verify(qualityGateStatusCalculatorMock).withUpdatedReportStatus(
        originalReport
      );

      verify(qualityGateReportRepositoryMock).save(
        qualityGateReportWithUpdatedStatus
      );
    }

    @Test
    void shouldLogWarningAndReturn_whenQualityGateConfigNotFound() throws QualityGateNotFoundException {
      var originalReport = QualityGateReport.builder()
        .calculationId(CALCULATION_ID)
        .qualityGateConfigName(QUALITY_GATE_CONFIG_NAME)
        .reportParameter(mock())
        .build();

      doReturn(Optional.of(originalReport))
        .when(qualityGateReportRepositoryMock)
        .findById(CALCULATION_ID);

      doThrow(
        QualityGateNotFoundException.forGateName(QUALITY_GATE_CONFIG_NAME)
      )
        .when(qualityGateServiceMock)
        .findQualityGateConfigByName(QUALITY_GATE_CONFIG_NAME);

      var event = new OpenApiCoverageResponseEvent(
        mock(ApiInformation.class),
        emptySet()
      );

      fixture.updateReportWithOpenApiCoverageResults(CALCULATION_ID, event);

      verifyNoInteractions(apiTestResultMapperMock);
      verifyNoInteractions(apiTestResultLinkerMock);
      verifyNoInteractions(qualityGateStatusCalculatorMock);
      verify(qualityGateReportRepositoryMock, never()).save(any());
    }
  }

  @Nested
  class InitializeQualityGateCalculationTest {

    @Test
    void shouldPersistReportAndApiTests_andDelegateDispatch() throws QualityGateNotFoundException {
      var qualityGateConfigName = "test-config";
      var apiTest = ApiTest.builder()
        .serviceName("test-service")
        .apiName("test-api")
        .apiVersion("test-api-version")
        .apiType(OPENAPI.getVal())
        .build();
      var apiTests = Set.of(apiTest);

      var reportParameter = ReportParameter.builder()
        .calculationId(UUID.fromString("41386eb3-7569-4944-a39f-0bdcadf15654"))
        .lookbackWindow("1d")
        .build();

      doReturn(new QualityGateConfig(qualityGateConfigName, emptySet(), 100))
        .when(qualityGateServiceMock)
        .findQualityGateConfigByName(qualityGateConfigName);

      var calculationId = "6f465636-2ea3-4279-80db-6ff1643df6af";
      var savedReport = minimalQualityGateReport(
        UUID.fromString(calculationId)
      );
      doReturn(savedReport)
        .when(qualityGateReportRepositoryMock)
        .saveAndFlush(any(QualityGateReport.class));

      doAnswer(returnsFirstArg())
        .when(apiTestRepositoryMock)
        .save(any(ApiTest.class));

      var span = otelTesting
        .getOpenTelemetry()
        .getTracer(getClass().getSimpleName())
        .spanBuilder("shouldPersistReportAndApiTests_andDelegateDispatch")
        .startSpan();

      QualityGateReport result;

      try (var _ = span.makeCurrent()) {
        result = fixture.initializeQualityGateCalculation(
          qualityGateConfigName,
          apiTests,
          reportParameter
        );
      } finally {
        span.end();
        assertThat(otelTesting.getSpans())
          .hasSize(1)
          .first()
          .satisfies(spanData ->
            assertThat(
              spanData
                .getAttributes()
                .get(AttributeKey.stringKey("report.calculationId"))
            ).isEqualTo(calculationId)
          );
      }

      assertThat(result).isNotNull();
      assertThat(result.getApiTests())
        .hasSize(1)
        .allSatisfy(persistedApiTest ->
          assertThat(persistedApiTest.getQualityGateReport()).isEqualTo(
            savedReport
          )
        );

      ArgumentCaptor<QualityGateReport> reportCaptor = captor();
      verify(qualityGateReportRepositoryMock).saveAndFlush(
        reportCaptor.capture()
      );
      assertThat(reportCaptor.getValue()).satisfies(
        r ->
          assertThat(r.getQualityGateConfigName()).isEqualTo(
            qualityGateConfigName
          ),
        r ->
          assertThat(r.getReportParameter().getLookbackWindow()).isEqualTo(
            reportParameter.getLookbackWindow()
          )
      );

      verify(apiTestRepositoryMock).flush();

      verify(dispatcherMock).dispatch(
        savedReport.getCalculationId(),
        savedReport.getCreatedAt(),
        savedReport.getReportParameter(),
        result.getApiTests()
      );

      assertThat(otelTesting.getSpans())
        .hasSize(1)
        .first()
        .satisfies(spanData ->
          assertThat(
            spanData
              .getAttributes()
              .get(AttributeKey.stringKey("report.calculationId"))
          ).isEqualTo(savedReport.getCalculationId().toString())
        );
    }

    @Test
    @VerifiesArch(ArchTraceables.ARCH_005_DISPATCH_AFTER_TRANSACTION_COMMIT)
    void shouldDeferDispatchUntilAfterCommit_whenTransactionIsActive() throws QualityGateNotFoundException {
      var qualityGateConfigName = "test-config";
      var apiTests = Set.of(
        ApiTest.builder()
          .serviceName("test-service")
          .apiName("test-api")
          .apiVersion("test-api-version")
          .apiType(OPENAPI.getVal())
          .build()
      );

      var reportParameter = ReportParameter.builder()
        .calculationId(UUID.fromString("41386eb3-7569-4944-a39f-0bdcadf15654"))
        .lookbackWindow("1d")
        .build();

      doReturn(new QualityGateConfig(qualityGateConfigName, emptySet(), 100))
        .when(qualityGateServiceMock)
        .findQualityGateConfigByName(qualityGateConfigName);

      var savedReport = minimalQualityGateReport(
        UUID.fromString("6f465636-2ea3-4279-80db-6ff1643df6af")
      );
      doReturn(savedReport)
        .when(qualityGateReportRepositoryMock)
        .saveAndFlush(any(QualityGateReport.class));

      doAnswer(returnsFirstArg())
        .when(apiTestRepositoryMock)
        .save(any(ApiTest.class));

      initSynchronization();
      setActualTransactionActive(true);

      try {
        var result = fixture.initializeQualityGateCalculation(
          qualityGateConfigName,
          apiTests,
          reportParameter
        );

        verify(dispatcherMock, never()).dispatch(any(), any(), any(), any());

        getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(dispatcherMock).dispatch(
          savedReport.getCalculationId(),
          savedReport.getCreatedAt(),
          savedReport.getReportParameter(),
          result.getApiTests()
        );
      } finally {
        clearSynchronization();
        setActualTransactionActive(false);
      }
    }

    @Test
    void shouldThrowQualityGateNotFoundException_whenQualityGateConfigNotFound() throws QualityGateNotFoundException {
      var qualityGateConfigName = "non-existent-config";
      var reportParameter = new ReportParameter();

      var cause = QualityGateNotFoundException.forGateName(
        qualityGateConfigName
      );
      doThrow(cause)
        .when(qualityGateServiceMock)
        .findQualityGateConfigByName(qualityGateConfigName);

      assertThatThrownBy(() ->
        fixture.initializeQualityGateCalculation(
          qualityGateConfigName,
          emptySet(),
          reportParameter
        )
      ).isEqualTo(cause);
    }
  }

  @Nested
  class UpdateTest {

    @Test
    void shouldDelegateToRepositoryAndReturnSavedReport() {
      var calculationId = UUID.fromString(
        "2e6f7b5a-93d1-4e3a-8b21-4a0e2d5c7f9b"
      );
      var report = QualityGateReport.builder()
        .calculationId(calculationId)
        .reportParameter(mock(ReportParameter.class))
        .build();
      var savedReport = new QualityGateReport();

      doReturn(savedReport).when(qualityGateReportRepositoryMock).save(report);

      var span = otelTesting
        .getOpenTelemetry()
        .getTracer(getClass().getSimpleName())
        .spanBuilder("shouldDelegateToRepositoryAndReturnSavedReport")
        .startSpan();

      QualityGateReport result;
      try (var _ = span.makeCurrent()) {
        result = fixture.update(report);
      } finally {
        span.end();
      }

      assertThat(result).isEqualTo(savedReport);

      assertThat(otelTesting.getSpans())
        .hasSize(1)
        .first()
        .satisfies(spanData ->
          assertThat(
            spanData
              .getAttributes()
              .get(AttributeKey.stringKey("report.calculationId"))
          ).isEqualTo(calculationId.toString())
        );
    }
  }

  @Nested
  class FindAllReportsTest {

    @Test
    void shouldDelegateToRepository_withNoFilters() {
      var pageable = Pageable.unpaged();
      Page<QualityGateReport> page = Page.empty();

      doReturn(page)
        .when(qualityGateReportRepositoryMock)
        .findAll(any(Specification.class), eq(pageable));

      Page<@NonNull QualityGateReport> result = fixture.findAllReports(
        null,
        null,
        null,
        pageable
      );

      assertThat(result).isEqualTo(page);
    }

    @Test
    void shouldDelegateToRepository_withFilters() {
      var pageable = Pageable.unpaged();
      Page<QualityGateReport> page = Page.empty();

      doReturn(page)
        .when(qualityGateReportRepositoryMock)
        .findAll(any(Specification.class), eq(pageable));

      Page<@NonNull QualityGateReport> result = fixture.findAllReports(
        "my-service",
        "my-api",
        "v1",
        pageable
      );

      assertThat(result).isEqualTo(page);
      verify(qualityGateReportRepositoryMock).findAll(
        any(Specification.class),
        eq(pageable)
      );
    }
  }

  /**
   * The edge the end-to-end duration is observed at: the report leaving the unfinished pair, which
   * it does once. Driven through a delivered coverage response because that is the only caller
   * that reaches it, with the status the aggregation arrives at stubbed per case.
   */
  @Nested
  class ReportDurationObservationTest {

    private static final UUID CALCULATION_ID = UUID.fromString(
      "0d0a4a7d-ecb9-4c5a-96f6-40c0ff2d8265"
    );
    private static final String QUALITY_GATE_CONFIG_NAME = "test-config";
    private static final Instant INITIATED_AT = Instant.parse(
      "2026-03-18T12:00:00Z"
    );

    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void observesTheReportFromItsOwnTriggeringInstant() throws QualityGateNotFoundException {
      deliverCoverageResponse(IN_PROGRESS, PASSED);

      verify(reportDurationTimerMock).recordAfterTransactionCommit(
        INITIATED_AT,
        PASSED
      );
    }

    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void observesNothingWhileResultsAreStillOutstanding() throws QualityGateNotFoundException {
      deliverCoverageResponse(IN_PROGRESS, IN_PROGRESS);

      verifyNoInteractions(reportDurationTimerMock);
    }

    /**
     * The other delivery path. A response carrying an error message finishes the report
     * exceptionally, which is as terminal as a verdict and ends the calculation just the same.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void observesAReportFinishedExceptionally() {
      var report = reportInStatus(IN_PROGRESS);

      doReturn(Optional.of(report))
        .when(qualityGateReportRepositoryMock)
        .findById(CALCULATION_ID);

      var apiInformation = mock(ApiInformation.class);

      doReturn(defaultApiTest())
        .when(qualityGateReportApiTestsFilterMock)
        .findApiTestMatchingApiInformationInQualityGateReport(
          report,
          apiInformation
        );

      doReturn(reportInStatus(FINISHED_EXCEPTIONALLY))
        .when(qualityGateStatusCalculatorMock)
        .withUpdatedReportStatus(report);

      fixture.updateReportWithOpenApiCoverageResults(
        CALCULATION_ID,
        new OpenApiCoverageResponseEvent(apiInformation, "coverage failed")
      );

      verify(reportDurationTimerMock).recordAfterTransactionCommit(
        INITIATED_AT,
        FINISHED_EXCEPTIONALLY
      );
    }

    /**
     * Reading the report before locking its row is what would let a sweep slip in between and be
     * observed twice, so the order of the two is the assertion.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void locksTheReportRowBeforeReadingIt() throws QualityGateNotFoundException {
      deliverCoverageResponse(IN_PROGRESS, PASSED);

      var inOrder = inOrder(qualityGateReportRepositoryMock);
      inOrder
        .verify(qualityGateReportRepositoryMock)
        .lockReportStatusByCalculationId(CALCULATION_ID);
      inOrder.verify(qualityGateReportRepositoryMock).findById(CALCULATION_ID);
    }

    /**
     * {@code PASSED} is not sticky, so a corrected result can flip an already observed report to
     * {@code FAILED} - the second edge, which carries no second observation.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void observesNothingWhenALaterResultFlipsAnObservedReport() throws QualityGateNotFoundException {
      deliverCoverageResponse(PASSED, FAILED);

      verifyNoInteractions(reportDurationTimerMock);
    }

    /**
     * A late result linked after the housekeeper swept the report: the sweep took the observation.
     */
    @Test
    @VerifiesSw(
      SwTraceables.SW_059_END_TO_END_DURATION_FROM_THE_TRIGGERING_INSTANT
    )
    void observesNothingOnAReportTheSweepAlreadyObserved() throws QualityGateNotFoundException {
      deliverCoverageResponse(TIMED_OUT, TIMED_OUT);

      verifyNoInteractions(reportDurationTimerMock);
    }

    private void deliverCoverageResponse(
      ReportStatus statusBeforeDelivery,
      ReportStatus statusAfterDelivery
    ) throws QualityGateNotFoundException {
      var report = reportInStatus(statusBeforeDelivery);

      doReturn(Optional.of(report))
        .when(qualityGateReportRepositoryMock)
        .findById(CALCULATION_ID);

      doReturn(
        new QualityGateConfig(
          QUALITY_GATE_CONFIG_NAME,
          Set.of("PATH_COVERAGE"),
          100
        )
      )
        .when(qualityGateServiceMock)
        .findQualityGateConfigByName(QUALITY_GATE_CONFIG_NAME);

      var apiInformation = mock(ApiInformation.class);
      var apiTest = defaultApiTest();

      doReturn(apiTest)
        .when(qualityGateReportApiTestsFilterMock)
        .findApiTestMatchingApiInformationInQualityGateReport(
          report,
          apiInformation
        );

      // A separate instance, QualityGateReport#withReportStatus writing in place: the aggregation's
      // answer has to be readable beside the status the delivery found.
      doReturn(reportInStatus(statusAfterDelivery))
        .when(qualityGateStatusCalculatorMock)
        .withUpdatedReportStatus(report);

      fixture.updateReportWithOpenApiCoverageResults(
        CALCULATION_ID,
        new OpenApiCoverageResponseEvent(apiInformation, emptySet())
      );
    }

    private QualityGateReport reportInStatus(ReportStatus reportStatus) {
      return QualityGateReport.builder()
        .calculationId(CALCULATION_ID)
        .qualityGateConfigName(QUALITY_GATE_CONFIG_NAME)
        .reportParameter(mock(ReportParameter.class))
        .reportStatus(reportStatus.getVal())
        .createdAt(INITIATED_AT)
        .build();
    }
  }
}
