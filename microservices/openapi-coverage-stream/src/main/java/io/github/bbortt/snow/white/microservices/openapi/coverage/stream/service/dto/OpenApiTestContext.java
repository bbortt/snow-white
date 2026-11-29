/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

package io.github.bbortt.snow.white.microservices.openapi.coverage.stream.service.dto;

import io.github.bbortt.snow.white.commons.event.dto.ApiInformation;
import io.github.bbortt.snow.white.commons.event.dto.AttributeFilter;
import io.github.bbortt.snow.white.commons.event.dto.OpenApiTestResult;
import io.swagger.v3.oas.models.OpenAPI;
import java.util.Set;
import lombok.With;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record OpenApiTestContext(
  ApiInformation apiInformation,
  OpenAPI openAPI,
  String lookbackWindow,
  Set<AttributeFilter> attributeFilters,
  WaiverContext waiverContext,
  // Filled in by the fetch phase, so the specification walk behind it bills there rather than to
  // the telemetry query whose span it would otherwise sit inside.
  @With @Nullable Set<String> requiredAttributeKeys,
  @With @Nullable Set<OpenTelemetryData> openTelemetryData,
  @With @Nullable Set<OpenApiTestResult> openApiTestResults
) {
  public OpenApiTestContext(
    ApiInformation apiInformation,
    OpenAPI openAPI,
    String lookbackWindow,
    Set<AttributeFilter> attributeFilters
  ) {
    this(
      apiInformation,
      openAPI,
      lookbackWindow,
      attributeFilters,
      WaiverContext.none(),
      null,
      null,
      null
    );
  }

  public OpenApiTestContext(
    ApiInformation apiInformation,
    OpenAPI openAPI,
    String lookbackWindow,
    Set<AttributeFilter> attributeFilters,
    WaiverContext waiverContext
  ) {
    this(
      apiInformation,
      openAPI,
      lookbackWindow,
      attributeFilters,
      waiverContext,
      null,
      null,
      null
    );
  }
}
