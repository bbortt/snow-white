# Operational telemetry sufficient to diagnose ingestion, correlation, and analysis behavior

<!-- markdownlint-disable MD036 -->

**Title**
Operational telemetry sufficient to diagnose ingestion, correlation, and analysis behavior

**Lens**: NF

**Status**: active

**Description**
Snow-White exposes its own operational telemetry — logs, metrics, traces of its internal
processing — covering spec ingestion, telemetry correlation, and analysis, so an operator can
diagnose a stuck or incorrect run without reading source code.
The domain metrics this quality needs come from two mechanisms and no third: durations derived in
the collector from Snow-White's own spans, and counts and gauges instrumented in application code
where no span can carry them
([ARCH-026](ARCH-026-durations-derived-from-spans-counts-instrumented.md)).
Both are built, and emit wherever a deployment runs them, beside the JVM and system metrics the
OpenTelemetry Java agent's auto-instrumentation provides by default: the derivation is configured
in the chart's collector and in the dev stack
([ARCH-027](ARCH-027-connector-reads-only-snow-whites-own-spans.md)), and the sync cycle's counts
are instrumented ([SW-057](SW-057-sync-cycle-counts-by-load-status.md)).
A deployment whose collector derives nothing and runs no sync job sees neither, which is a
property of that deployment rather than of this quality.
The report-coordinator half is still specified rather than emitted — the fan-out backlog and the
end-to-end duration ([SW-058](SW-058-fan-out-backlog-measured-by-age.md),
[SW-059](SW-059-end-to-end-duration-from-the-triggering-instant.md)) — because that module
registers no meter yet.
Logs and traces already cover the internal processing stages.

**Rationale**
A system built to observe other services' behavior would be self-undermining if its own failures
were opaque; the same OpenTelemetry-first posture Snow-White asks of its consumers applies to
Snow-White's own operation.

**Verification Description**
A review confirms each microservice emits structured logs and OpenTelemetry spans for its
processing stages.
A deliberately induced failure (e.g. an unreachable telemetry backend) must be diagnosable from
those signals alone.
For metrics specifically, that diagnosis is what the verifications of
[ARCH-026](ARCH-026-durations-derived-from-spans-counts-instrumented.md),
[ARCH-027](ARCH-027-connector-reads-only-snow-whites-own-spans.md),
[SW-055](SW-055-coverage-phases-are-the-span-boundary.md) through
[SW-059](SW-059-end-to-end-duration-from-the-triggering-instant.md),
[CON-017](CON-017-metric-dimensions-are-bounded.md) and
[CON-018](CON-018-own-traces-are-never-head-sampled.md) establish.

## Relations

**Related**

- [SYS-004](SYS-004-telemetry-ingestion-and-correlation.md) — one of the stages this
  covers

## Changes

- **2026-11-23** — Amended by `STR-030`: metrics are no longer unplanned.
  Two sentences stated their absence as a settled fact, and the increment makes one of them a
  statement about scope rather than about intent.
  The Description had recorded that metrics were limited to what the agent provides by default and
  that no custom, domain-specific metric was emitted yet; the first half still holds and stays,
  while the second gives way to the mechanisms `ARCH-026` assigns.
  What is emitted does not change here: the nine specs that carry these metrics are `planned`, so
  the Description names them as specified and leaves the claim of emission to the increment that
  promotes them.
  The Verification Description had deferred metric verification until such metrics existed; it now
  points at the nine specs that carry it.
  Nothing about the quality this spec requires changed — only the statement of how far it had been
  reached.
  The Relations section is deliberately untouched: the nine new specs realize this one and name it
  themselves, which is the direction relations run in this corpus, and listing them here would
  invert it for one spec alone.

- **2026-12-10** — Dropped the "today" the entry above kept.
  That paragraph deferred the claim of emission to the increment that promotes the metric specs,
  and this is that increment for the derivation and the first instrumented counter: both
  mechanisms now emit, so stating their absence as current fact had become wrong.
  The report-coordinator meters are named as the part that is still specified only, which keeps
  the paragraph a statement about scope rather than about intent.
  Nothing about the quality this spec requires changed.
