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
It is also the cheapest regression test for a renamed metric, which is the breakage this feature
is most exposed to and the one no unit test can see.

**Problem / Context**
The end-to-end job already does the expensive part.
`e2e-tests` in `build.yml` starts the whole product from the root `docker-compose.yaml`, waits for
`api-gateway` and the collector, uploads prereleases through the CLI, and drives one real
calculation.
It asserts the calculation's own verdict and nothing about telemetry, although the stack it just
started contains a complete telemetry backend: `grafana/otel-lgtm` is a service in that compose
file, and the collector forwards traces, metrics and logs to it.

Three gaps sit between that job and a rendered board.

The e2e stack derives no span metrics.
The `span_metrics` connector exists only in the Helm chart's collector configmap; the root
`otel-collector/config.yaml` is the replay configuration and carries no connector at all.
So the `snow.white.span.*` series a duration panel would query are absent from exactly the stack
the suite runs, and the two configurations are deliberately not copies of each other.
Whether the code-instrumented meters arrive is a second, separate question: the agent's Micrometer
bridge reads `Metrics.globalRegistry` only when a deployment asks it to.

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
Whether the end-to-end collector gains the chart's connector — which makes the suite exercise the
derivation a customer gets, at the cost of a second place that configuration lives — or whether the
asserted half of the board is limited to the code-instrumented meters.
And how the check waits: a derived histogram's first scrapes are legitimately empty, so the step
polls for the series with a timeout rather than sleeping, or the job gains a flake nobody can
reproduce locally.

**Acceptance Criteria**

- A dashboard JSON lives in the repository and is provisioned into the Grafana of both the dev
  stack and the end-to-end stack from that one file.
- Every panel queries a metric fixed by a spec, and the review confirms each panel's query against
  that spec's name and dimensions.
- The end-to-end job fails when the board does not load, or when a panel reports no data after a
  calculation that succeeded.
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
