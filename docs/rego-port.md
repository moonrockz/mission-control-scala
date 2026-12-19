# Run a shared Rego policy on the JVM

**Agreed direction, 19 December 2026.** Mission Control Suite ADR 0004
selects `moonrockz/rego-scala` for a Scala implementation of the engine
being extracted to `moonrockz/rego.mbt`. This page describes a future
consumer. The [capability inventory](port.md) records current behavior.

## RE3 · Report the same missing owner

A reviewer validates an accepted decision. Without an owner, the reviewer
sees one finding pointing to that decision. After the owner is added, the
finding disappears. Use the [MoonBit example](https://github.com/moonrockz/mission-control/blob/51ab24cbfbfe01038b8068b93117b09dad08b8ff/pkgs/knowledge/packs/rego_policy_test.mbt)
as the starting point. Pin RE1's portable cases before claiming parity.

1. In `rego-scala`, run the supplied source, query and JSON inputs on a JVM.
   Compare observable results with the pinned upstream report. Preserve
   distinctions between an empty result, an undefined decision and a failed
   evaluation. Exercise invalid syntax, an unsupported operation and a
   resource limit. Report gaps explicitly.
2. In `mission-control-scala`, adapt one standalone metadata export to
   that engine. Project the documents, run `data.okf.decisions.deny` and
   compare the rule name, path, message, severity and exit status. Test
   that the report can distinguish an evaluation error from a pass.
   In the reference example, the host warns about `status: accepted` even
   after the missing-owner finding clears. Compare that warning separately.
3. Repeat in a clean JVM environment with no MoonBit toolchain, executables,
   compiled Wasm engine or remote evaluator. Use stored reference evidence.
   Keep the existing consumer path available until its required cases pass.

## Keep the language and the product separate

The engine owns Rego language behavior. The product owns document
projection, metadata discovery, rule configuration, scoring and enforcement.
Use a reviewed revision of `moonrockz/mission-control-suite`. Read
`kb/designs/policy-contracts.md` and `kb/proposals/rule-pack-sources.md`.
Use `kb/requirements/rule-pack-tests.md` for planned checks.
Pin the shared cases and expected results locally. Compare the projected
document, effective settings, findings and grade independently of engine
results. Start with the suite's `adr-owner` case as a separate host check.
That declarative rule alone cannot demonstrate Rego support.

Keep Kyo effects at the execution boundary. Use Scala 3, sbt 2, Kyo tests,
Cucumber-Scala for portable journeys and Laika for the Scala documentation.

Start on the JVM. Track Scala.js and Scala Native support separately.
Compare exact decimals, built-ins, imports, conflicts, error categories and
budget exhaustion in later cases. Shared behavior does not require identical
internal step counts. Keep release evidence specific to the tested targets.

## Evidence for switching a consumer

Follow the [shared comparison process](https://github.com/moonrockz/moonbase/blob/82c4668eff6bfda7f2bf172f584350aa36d031b4/kb/standards/conformance-cases.md).
Record case IDs, fixture digest, engine and consumer revisions, target,
outcomes and exclusions. Missing, skipped, stale or failing required cases
leave parity open. Treat the first successful comparison as evidence for
that journey alone. Decide on migration separately for each consumer.
