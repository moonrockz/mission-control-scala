# Scala capability inventory

This initial inventory tracks the [Mission Control reference revision](https://github.com/moonrockz/mission-control/tree/d4fe18a90aa725dc6a84b3b60e3e72f0c7f32944) and [Moonbase Scala roadmap](https://github.com/moonrockz/moonbase/blob/82c4668eff6bfda7f2bf172f584350aa36d031b4/kb/plans/scala-ports.md). The impact query is new work against the suite's [engineering requirements](https://github.com/moonrockz/mission-control-suite/blob/548792126a194874b376c205ef9424121565cdf5/kb/requirements/requirement-impact-erd.md). No existing consumer has switched implementations.

## Available capabilities and remaining work

| Area | What runs in Scala | Remaining scope |
| --- | --- | --- |
| Local impact analysis | CLI and JSON report over explicit RDF dependencies, [RACI assignments and their sources](planning.md#find-who-investigates-the-gap), baseline route coverage and review references. The [baseline scorecards](planning.md#read-the-baseline-scorecards) track scope links and verification. Two scenarios compare [evidence applicability](planning.md#decide-which-results-still-apply) using local input digests and accepted producers | General rule edits, authenticated identity, configurable rubrics and the rest of the [suite test plan](https://github.com/moonrockz/mission-control-suite/blob/548792126a194874b376c205ef9424121565cdf5/kb/requirements/requirement-impact-tests.md) |
| Dictionary and knowledge | [Named local dictionaries and knowledge bases](impact.md#use-folders-from-other-checkouts), RDF Scala datasets, RDF4J Turtle input, explicit Markdown requirement maps and dictionary subproperties | Built-in and installed vocabulary layers, general Markdown ingestion, validation, provenance and scoring parity |
| Repository tools | Deferred | OpenSpec, factory bundles, port status, lock changes and cross-language diagnostics |
| Rego evaluation | Planned | [Compare one policy on the JVM](rego-port.md) using the proposed `moonrockz/rego-scala` engine and pinned MoonBit cases |
| Project CLI | Deferred | Register, list, validate, report invalid documents and reopen persisted state |
| Headless JVM server | Deferred | Moon-Lander hosting and configuration, concurrent authorization checks, restart, cancellation and cleanup |
| Event history and workflows | Eventing JSONL 0.7.0 stores [local forecast history](planning.md#keep-the-original-forecast) with version checks on append | External evidence availability, saved decisions and delivery workflows |
| Web, desktop and extensions | Deferred | Preserve user journeys, evaluate optional guest runtimes and verify permissions |

## Proposed work

[Compare the Harbor Desk pilot](harbor-desk-design.md)
follows Maya's decision. [Live workspaces](live-workspaces.md) covers local
observation and a gradual handoff between MoonBit and Scala. The
[Rego port](rego-port.md) starts with a missing owner on an accepted decision.

## Verification limits

- The Kyo tests cover requirement declarations, planned checks, revision-bound claims, graph traversal, input failures, ambiguity, evidence counts, stable comparison and forecast replay.
- The Cucumber-Scala binding runs two Harbor Desk scenarios and four Account regression scenarios. The Account tags point to related product requirements and do not certify complete fulfillment.
- The sample evidence, review and people are fictional.

Use the same fixture and identifiers for future cross-language checks. Keep test outcomes, target, implementation revision and fixture digest together. A successful Scala query alone establishes no MoonBit parity. Packaging has been exercised locally on macOS with JDK 25, Scala 3.9.0 and sbt 2.1.2. Other environments remain unverified.
