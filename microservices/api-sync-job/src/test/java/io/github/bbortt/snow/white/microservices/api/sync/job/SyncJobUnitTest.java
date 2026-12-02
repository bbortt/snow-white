/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.api.sync.job;

import static io.github.bbortt.snow.white.microservices.api.sync.job.domain.model.ApiLoadStatus.LOADED;
import static io.github.bbortt.snow.white.microservices.api.sync.job.domain.model.ApiLoadStatus.PUBLISHED;
import static io.github.bbortt.snow.white.microservices.api.sync.job.domain.model.ApiLoadStatus.PUBLISH_DEFERRED;
import static java.util.Collections.emptyList;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import clew.traceables.clew.SwTraceables;
import clew.traceables.clew.annotation.VerifiesSw;
import io.github.bbortt.snow.white.microservices.api.sync.job.domain.model.ApiInformation;
import io.github.bbortt.snow.white.microservices.api.sync.job.domain.model.ApiLoadStatus;
import io.github.bbortt.snow.white.microservices.api.sync.job.processing.ApiSyncProcessor;
import io.github.bbortt.snow.white.microservices.api.sync.job.service.ApiCatalogService;
import io.github.bbortt.snow.white.microservices.api.sync.job.service.CachingService;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestClientResponseException;

@ExtendWith({ MockitoExtension.class })
class SyncJobUnitTest {

  @Mock
  private ApiCatalogService apiCatalogService1;

  @Mock
  private ApiCatalogService apiCatalogService2;

  @Mock
  private ApiSyncProcessor apiSyncProcessor;

  @Mock
  private CachingService cachingService;

  private SimpleMeterRegistry meterRegistry;

  private SyncJob fixture;

  @Captor
  private ArgumentCaptor<List<Supplier<ApiInformation>>> suppliersCaptor;

  @Captor
  private ArgumentCaptor<UnaryOperator<ApiInformation>> publisherCaptor;

  @BeforeEach
  void setup() {
    meterRegistry = new SimpleMeterRegistry();

    fixture = new SyncJob(
      List.of(apiCatalogService1, apiCatalogService2),
      apiSyncProcessor,
      cachingService,
      meterRegistry
    );
  }

  @Nested
  class ConstructorTest {

    @Test
    void shouldAssignAllFields() {
      assertThat(fixture).hasNoNullFieldsOrProperties();
    }
  }

  @Nested
  class SyncCatalogTest {

    @BeforeEach
    void setup() throws InterruptedException {
      fixture = new SyncJob(
        List.of(apiCatalogService1, apiCatalogService2),
        apiSyncProcessor,
        cachingService,
        meterRegistry
      );

      // default processor behaviour
      when(apiSyncProcessor.process(any(), any())).thenReturn(
        Map.of(LOADED, 0L)
      );
    }

    @Test
    void shouldCollectAllSuppliersAndDelegateToProcessor() throws InterruptedException {
      Supplier<ApiInformation> s1 = mock();
      Supplier<ApiInformation> s2 = mock();
      Supplier<ApiInformation> s3 = mock();

      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        List.of(s1, s2)
      );

      when(apiCatalogService2.getApiSpecificationLoaders()).thenReturn(
        List.of(s3)
      );

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(
        suppliersCaptor.capture(),
        publisherCaptor.capture()
      );

      assertThat(suppliersCaptor.getValue()).containsExactly(s1, s2, s3);
    }

    @Test
    void shouldPublishLoadedApisViaProcessorCallback() throws InterruptedException {
      ApiInformation api = new ApiInformation().withLoadStatus(LOADED);

      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        List.of(() -> api)
      );

      when(apiCatalogService2.getApiSpecificationLoaders()).thenReturn(
        emptyList()
      );

      when(cachingService.apiInformationIndexed(api)).thenReturn(false);
      when(cachingService.publishApiInformation(api)).thenReturn(true);

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(
        suppliersCaptor.capture(),
        publisherCaptor.capture()
      );

      UnaryOperator<ApiInformation> callback = publisherCaptor.getValue();

      assertThat(callback.apply(api))
        .extracting(ApiInformation::getLoadStatus)
        .isEqualTo(PUBLISHED);

      verify(cachingService).apiInformationIndexed(api);
      verify(cachingService).publishApiInformation(api);
    }

    @Test
    @VerifiesSw(SwTraceables.SW_035_INDEX_OUTAGE_DEFERS_TO_NEXT_CYCLE)
    void shouldNotReportPublishWhichTheIndexDidNotAccept() throws InterruptedException {
      ApiInformation api = new ApiInformation().withLoadStatus(LOADED);

      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        List.of(() -> api)
      );

      when(apiCatalogService2.getApiSpecificationLoaders()).thenReturn(
        emptyList()
      );

      when(cachingService.apiInformationIndexed(api)).thenReturn(false);
      when(cachingService.publishApiInformation(api)).thenReturn(false);

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(
        suppliersCaptor.capture(),
        publisherCaptor.capture()
      );

      UnaryOperator<ApiInformation> callback = publisherCaptor.getValue();

      assertThat(callback.apply(api))
        .extracting(ApiInformation::getLoadStatus)
        .isEqualTo(PUBLISH_DEFERRED);

      verify(cachingService).publishApiInformation(api);
    }

    @Test
    void shouldSkipAlreadyIndexedApis() throws InterruptedException {
      ApiInformation api = new ApiInformation().withLoadStatus(LOADED);

      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        List.of(() -> api)
      );

      when(cachingService.apiInformationIndexed(api)).thenReturn(true);

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(
        suppliersCaptor.capture(),
        publisherCaptor.capture()
      );

      UnaryOperator<ApiInformation> callback = publisherCaptor.getValue();

      assertThat(callback.apply(api))
        .extracting(ApiInformation::getLoadStatus)
        .isEqualTo(LOADED);

      verify(cachingService).apiInformationIndexed(api);
      verify(cachingService, never()).publishApiInformation(any());
    }

    @Test
    void shouldSkipNonLoadedApis() throws InterruptedException {
      ApiInformation api = new ApiInformation().withLoadStatus(
        ApiLoadStatus.LOAD_FAILED
      );

      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        List.of(() -> api)
      );

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(
        suppliersCaptor.capture(),
        publisherCaptor.capture()
      );

      UnaryOperator<ApiInformation> callback = publisherCaptor.getValue();

      assertThat(callback.apply(api))
        .extracting(ApiInformation::getLoadStatus)
        .isEqualTo(ApiLoadStatus.LOAD_FAILED);

      verifyNoInteractions(cachingService);
    }

    @Test
    void shouldHandleEmptyCatalogServices() throws InterruptedException {
      fixture = new SyncJob(
        emptyList(),
        apiSyncProcessor,
        cachingService,
        meterRegistry
      );

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(eq(emptyList()), any());
    }

    @Test
    void shouldCatchExceptionsOccurringDuringPublishing() throws InterruptedException {
      ApiInformation api = new ApiInformation().withLoadStatus(LOADED);

      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        List.of(() -> api)
      );

      when(apiCatalogService2.getApiSpecificationLoaders()).thenReturn(
        emptyList()
      );

      when(cachingService.apiInformationIndexed(api)).thenReturn(false);
      doThrow(mock(RestClientResponseException.class))
        .when(cachingService)
        .publishApiInformation(api);

      fixture.syncCatalog();

      verify(apiSyncProcessor).process(
        suppliersCaptor.capture(),
        publisherCaptor.capture()
      );

      UnaryOperator<ApiInformation> callback = publisherCaptor.getValue();

      assertThat(callback.apply(api))
        .extracting(ApiInformation::getLoadStatus)
        .isEqualTo(PUBLISH_DEFERRED);

      verify(cachingService).apiInformationIndexed(api);
      verify(cachingService).publishApiInformation(api);
    }
  }

  @Nested
  class SpecificationCounterTest {

    private static final String SPECIFICATIONS_COUNTER =
      "snow.white.sync.specifications";
    private static final String LOAD_STATUS_TAG = "snow.white.load.status";

    @BeforeEach
    void setup() {
      when(apiCatalogService1.getApiSpecificationLoaders()).thenReturn(
        emptyList()
      );
      when(apiCatalogService2.getApiSpecificationLoaders()).thenReturn(
        emptyList()
      );
    }

    @Test
    @VerifiesSw(SwTraceables.SW_057_SYNC_CYCLE_COUNTS_BY_LOAD_STATUS)
    void shouldCountEverySpecificationUnderTheStatusItReached() throws InterruptedException {
      when(apiSyncProcessor.process(any(), any())).thenReturn(
        Map.of(PUBLISHED, 7L, PUBLISH_DEFERRED, 2L, LOADED, 1L)
      );

      fixture.syncCatalog();

      assertThat(counterFor(PUBLISHED)).isEqualTo(7D);
      assertThat(counterFor(PUBLISH_DEFERRED)).isEqualTo(2D);
      assertThat(counterFor(LOADED)).isEqualTo(1D);
    }

    /**
     * The deferral that distinguishes an index outage from a cycle with nothing
     * to publish is the whole point of the dimension, so it is asserted apart
     * from the other statuses rather than only as one entry in a map.
     */
    @Test
    @VerifiesSw({
      SwTraceables.SW_035_INDEX_OUTAGE_DEFERS_TO_NEXT_CYCLE,
      SwTraceables.SW_057_SYNC_CYCLE_COUNTS_BY_LOAD_STATUS,
    })
    void shouldSeparateDeferredPublicationsFromTheOnesTheIndexAlreadyHeld() throws InterruptedException {
      when(apiSyncProcessor.process(any(), any())).thenReturn(
        Map.of(PUBLISH_DEFERRED, 3L, LOADED, 4L)
      );

      fixture.syncCatalog();

      assertThat(counterFor(PUBLISH_DEFERRED)).isEqualTo(3D);
      assertThat(counterFor(LOADED)).isEqualTo(4D);
    }

    /**
     * Every constant reaches the metric under its own name: the ten are not
     * interchangeable to an operator, and collapsing any of them into a success
     * or failure bucket would leave only "somebody should be talked to".
     */
    @ParameterizedTest
    @EnumSource(ApiLoadStatus.class)
    @VerifiesSw(SwTraceables.SW_057_SYNC_CYCLE_COUNTS_BY_LOAD_STATUS)
    void shouldTagTheCounterWithTheLoadStatusConstantItself(
      ApiLoadStatus loadStatus
    ) throws InterruptedException {
      when(apiSyncProcessor.process(any(), any())).thenReturn(
        Map.of(loadStatus, 1L)
      );

      fixture.syncCatalog();

      assertThat(counterFor(loadStatus)).isEqualTo(1D);
    }

    /**
     * The load status is the counter's only dimension, and it is drawn from a
     * bounded set. An unbounded one - the API identity, say - would multiply the
     * series by the catalog's size.
     */
    @Test
    @VerifiesSw(SwTraceables.SW_057_SYNC_CYCLE_COUNTS_BY_LOAD_STATUS)
    void shouldDimensionTheCounterByTheLoadStatusAlone() throws InterruptedException {
      when(apiSyncProcessor.process(any(), any())).thenReturn(
        Map.of(PUBLISHED, 1L)
      );

      fixture.syncCatalog();

      var counter = requireNonNull(
        meterRegistry.find(SPECIFICATIONS_COUNTER).counter()
      );

      assertThat(counter.getId().getTags())
        .extracting(Tag::getKey)
        .containsExactly(LOAD_STATUS_TAG);
    }

    @Test
    void shouldNotCountAStatusTheCycleDidNotReach() throws InterruptedException {
      when(apiSyncProcessor.process(any(), any())).thenReturn(
        Map.of(PUBLISHED, 1L)
      );

      fixture.syncCatalog();

      assertThat(
        meterRegistry
          .find(SPECIFICATIONS_COUNTER)
          .tag(LOAD_STATUS_TAG, PUBLISH_DEFERRED.name())
          .counter()
      ).isNull();
    }

    /**
     * An aborted cycle has no aggregate to emit - the processor rethrows instead
     * of returning one - so a partial pass must not be counted as a whole one.
     */
    @Test
    void shouldCountNothingWhenTheCycleAborts() throws InterruptedException {
      when(apiSyncProcessor.process(any(), any())).thenThrow(
        new IllegalStateException("aborted")
      );

      assertThatThrownBy(() -> fixture.syncCatalog()).isInstanceOf(
        IllegalStateException.class
      );

      assertThat(
        meterRegistry.find(SPECIFICATIONS_COUNTER).counters()
      ).isEmpty();
    }

    private double counterFor(ApiLoadStatus loadStatus) {
      return requireNonNull(
        meterRegistry
          .find(SPECIFICATIONS_COUNTER)
          .tag(LOAD_STATUS_TAG, loadStatus.name())
          .counter()
      ).count();
    }
  }
}
