/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */
package io.github.bbortt.snow.white.microservices.openapi.coverage.stream;

import static java.lang.Long.parseLong;
import static java.time.Instant.now;
import static lombok.AccessLevel.PRIVATE;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import lombok.NoArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the span names Snow-White emits about itself.
 * <p>
 * Both instances export their own traces to the apptest collector, whose {@code traces/own}
 * pipeline writes them back onto a Kafka topic as {@code otlp_json} - deliberately not into
 * InfluxDB or Tempo, which are the backends the instances query to compute coverage.
 * <p>
 * Unlike a unit test, this observes what the OpenTelemetry agent actually produced: the apptest
 * image runs with {@code -javaagent} and {@code OTEL_JAVAAGENT_ENABLED=true}, so a
 * {@code @WithSpan} annotation has an effect here and nowhere else in the test pyramid.
 */
@NoArgsConstructor(access = PRIVATE)
final class OwnSpanNames {

  private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

  /**
   * Polls until every expected name has been seen, or the timeout expires. Returns what was
   * found either way, so a failing assertion can name what is missing rather than just timing
   * out.
   * <p>
   * Only spans that started at or after {@code startedAt} count. The topic is retained across
   * scenarios and both instances, and the phase names are fixed by the code rather than by the
   * scenario, so an earlier calculation's spans carry exactly the names being waited for.
   */
  static Set<String> awaitAll(
    String bootstrapServers,
    String topic,
    Set<String> expected,
    Instant startedAt,
    Duration timeout
  ) {
    var properties = new Properties();
    properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    properties.put(
      ConsumerConfig.GROUP_ID_CONFIG,
      "own-spans-" + UUID.randomUUID()
    );
    properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    properties.put(
      ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
      StringDeserializer.class
    );
    properties.put(
      ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
      StringDeserializer.class
    );

    var found = new HashSet<String>();
    var deadline = now().plus(timeout);
    var floorUnixNano =
      startedAt.getEpochSecond() * 1_000_000_000L + startedAt.getNano();

    try (var consumer = new KafkaConsumer<String, String>(properties)) {
      // Subscribe rather than assign: the collector's exporter auto-creates the topic on its
      // first export, so it may not exist yet when this starts.
      consumer.subscribe(List.of(topic));

      while (now().isBefore(deadline) && !found.containsAll(expected)) {
        consumer
          .poll(Duration.ofSeconds(2))
          .forEach(record ->
            collectInto(found, record.value(), expected, floorUnixNano)
          );
      }
    }

    return found;
  }

  private static void collectInto(
    Set<String> found,
    String otlpJson,
    Set<String> expected,
    long floorUnixNano
  ) {
    JsonNode root;
    try {
      root = JSON_MAPPER.readTree(otlpJson);
    } catch (RuntimeException e) {
      // A tombstone or a non-OTLP record must not discard the names already found: the caller
      // reports those, and losing them turns a precise assertion failure into a bare timeout.
      return;
    }

    root.path("resourceSpans").forEach(resourceSpans ->
      resourceSpans.path("scopeSpans").forEach(scopeSpans ->
        scopeSpans.path("spans").forEach(span -> {
          var name = span.path("name").asString();
          if (
            expected.contains(name) && startedAfterFloor(span, floorUnixNano)
          ) {
            found.add(name);
          }
        })
      )
    );
  }

  /**
   * OTLP JSON renders the uint64 timestamp as a string. A span without one is treated as too
   * old, so a format change times the assertion out rather than passing it on stale spans.
   */
  private static boolean startedAfterFloor(JsonNode span, long floorUnixNano) {
    try {
      return (
        parseLong(span.path("startTimeUnixNano").asString("0")) >= floorUnixNano
      );
    } catch (NumberFormatException e) {
      return false;
    }
  }
}
