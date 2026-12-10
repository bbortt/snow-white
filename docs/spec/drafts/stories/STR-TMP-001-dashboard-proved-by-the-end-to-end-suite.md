# Snow-White ships a dashboard for its own metrics, and the end-to-end suite proves the board renders against a real calculation

<!-- markdownlint-disable MD036 -->

**Title**
Snow-White ships a dashboard for its own metrics, and the end-to-end suite proves the board renders
against a real calculation

**Status**: planned

**Business Value**
[STR-030](../../stories/STR-030-domain-metrics-derived-from-spans-and-counts.md) promises that an
operator can put Snow-White's own behaviour on a dashboard.
It delivers the series and leaves the board to be invented per deployment, which means the one
artefact an operator actually looks at is the one part nobody reviews.
Shipping the board makes the promise concrete, and makes the metric names a published contract
rather than an internal detail.

The suite that renders it is worth more than the board.
Every metric in that increment is verified where it is produced — a connector configuration that
validates, meters a `MeterRegistry` confirms are registered — and nothing anywhere asserts that a
series reaches a backend and answers a query.
A board that renders after a real calculation is the only check that crosses the whole path at
once: span, collector, derivation, backend, query.
It is also the only regression test for a renamed metric, which is the breakage this feature is
most exposed to and the one no unit test can see — though it catches the rename on the weekly run
rather than on the pull request, for the reason the next section gives.

**Problem / Context**
The end-to-end job already does the expensive part.
`e2e-tests` in `build.yml` starts the whole product from the root `docker-compose.yaml`, waits for
`api-gateway` and the collector, uploads prereleases through the CLI, and drives one real
calculation.
It asserts the calculation's own verdict and nothing about telemetry, although the stack it just
started contains a complete telemetry backend: `grafana/otel-lgtm` is a service in that compose
file, and the collector forwards traces, metrics and logs to it.

That job runs on the weekly schedule or on an `include:e2e` label, and a label applied by the
`labeler` job cannot start it — a run created by `GITHUB_TOKEN` raises no workflow event, as the
note at the top of `pull-requests.yml` records.
So a path filter cannot make this check guard the pull request that renames a metric, and the
guard is the weekly run plus whoever labels deliberately.
Treating that as the design rather than as a defect is what keeps the check off the critical path
of every pull request, which is why the job is gated in the first place.

Three gaps sit between that job and a rendered board.

The end-to-end stack derives no span metrics, and it is the only stack that does not.
The `span_metrics` connector renders in the Helm chart's collector configmap and is configured in
`dev/otel-collector/config.yaml`; the root `otel-collector/config.yaml` the end-to-end job mounts
is the replay configuration and carries no connector at all.
So the `snow.white.span.*` series a duration panel queries are absent from exactly the stack the
suite runs.
Those three configurations share component names rather than contents, which is why the gap is
closed deliberately rather than by copying one into another.

Nor can a code-instrumented meter stand in for them there.
The root `docker-compose.yaml` runs six services, and `api-sync-job` is not among them, so
`SW-057`'s cycle counts — the one instrumented metric that exists — have no producer in that
stack at all.
Even with one, arrival would not be given: the agent's Micrometer bridge reads
`Metrics.globalRegistry` only when a deployment asks it to.

The e2e stack's Grafana is also unreachable and empty.
It joins the `internal` network only, publishes no port, and mounts no dashboards.
The dev stack is the opposite and is the precedent to follow: it publishes Grafana on `15000`,
provisions `dev/grafana/dashboards` into the container, and already ships one board
(`kafka-metrics.json`) built that way.

A screenshot needs a browser, and the e2e job has none.
It installs Node and pnpm; Playwright and its chromium come with `api-gateway`'s `e2e` Maven
profile, in a different job.
`playwright.config.ts` already takes a `PLAYWRIGHT_BASE_URL`, so the tool is in the repository and
the question is only where the new check is configured and what installs the browser.

The Helm chart is not a delivery route for the board.
It deploys no Grafana — `tempo` and `influxdb` are query backends for coverage, not a UI — so for a
chart deployment the board can only be published for import.

**Solution Approach**
The dashboard is a JSON file in the repository, provisioned into the dev and the end-to-end stacks
by the mechanism `kafka-metrics.json` already uses, and published for import where a deployment
brings its own Grafana.
One board, one source, so the thing CI looks at is the thing an operator gets.

Every panel names a metric some spec already fixes.
A panel with no spec'd source is a defect in the board, not a gap in the corpus: this story adds no
metric and renames none.

The check runs as a step after the calculation and before the stack goes away, which in a GitHub
job means after `calculate` with no teardown step of its own to precede — the stack dies with the
runner.
It drives the existing Playwright, opens the board, asserts each panel resolved to data, and
uploads the screenshot as an artifact.
It runs even when the calculation failed, because a board showing where the pipeline stopped is
worth more on a red run than on a green one.

Two decisions this story has to take rather than discover.
The first is how the end-to-end collector gains a derivation, since nothing else in that stack
produces a domain metric: the connector is configured there as it is in the dev stack and the
chart, which is a fourth place that configuration lives and has to stay in step, or the job stops
using the replay configuration.
Adding `api-sync-job` to that compose file to get an instrumented meter instead is the larger
change and buys one counter.
The second is how the check waits: a derived histogram's first scrapes are legitimately empty, so
the step polls for the series with a timeout rather than sleeping, or the job gains a flake nobody
can reproduce locally.

**Acceptance Criteria**

- A dashboard JSON lives in the repository and is provisioned into the Grafana of both the dev
  stack and the end-to-end stack from that one file.
- Every panel queries a metric fixed by a spec, and the review confirms each panel's query against
  that spec's name and dimensions.
- The board carries no panel for a metric nothing emits yet: a panel for the report-coordinator
  meters arrives with those specs, so an operator never meets a board that greets them with "No
  data" by design.
- The end-to-end job fails when the board does not load, or when any panel the end-to-end stack
  has a producer for reports no data after a calculation that succeeded.
  Which panels those are is named in the check, not inferred at runtime, so a panel that stops
  being populated fails rather than being skipped.
- A screenshot of the board is uploaded as an artifact on every end-to-end run, including a run
  whose calculation failed.
- The check introduces no second browser automation tool: it runs on the Playwright already
  configured in this repository.
- Two consecutive runs of the job reach the same verdict, with the wait for a first non-empty
  scrape explicit rather than a fixed sleep.
- The documentation tells an operator how to import the board into a Grafana the chart did not
  deploy.

**Out of scope**

- Pixel or image diffing of the board.
  The assertion is that panels resolved to data.
- Alert rules and thresholds.
  The dashboard is the view; paging on it is a later increment.
- Any new metric, and any rename of an existing one.
- A board for the coverage of a customer's APIs.
  This one shows Snow-White's own behaviour.
- Installing or managing a Grafana for a chart deployment.

## Relations

**Related**

- [STR-030](../../stories/STR-030-domain-metrics-derived-from-spans-and-counts.md) — the increment
  that produces every series this board shows
- [NF-001](../../specs/NF-001-operational-observability.md) — the observability quality a rendered
  board is the first end-to-end evidence for
- [ARCH-027](../../specs/ARCH-027-connector-reads-only-snow-whites-own-spans.md) — the derivation
  whose absence from the end-to-end collector is this story's first decision
- [CON-017](../../specs/CON-017-metric-dimensions-are-bounded.md) — the dimension set a panel's
  grouping must stay inside
- [SW-057](../../specs/SW-057-sync-cycle-counts-by-load-status.md) — the code-instrumented counter
  whose arrival at a backend nothing currently proves
