# Mission Control Scala

[Read the guides](https://moonrockz.github.io/mission-control-scala/)

Explore the consequences of changing a requirement before editing it. This first JVM CLI traces explicitly declared dependencies in a local RDF workspace and compares the scope of two possible changes.

## Try the Account journey

With a JDK and sbt 2, run the following from the repository root. The first build downloads the pinned dependencies. The staged CLI works offline with a JVM alone. Keep the JAR and its adjacent `lib/` folder together.

```sh
sbt test
sbt stage
java -jar target/mission-control/mission-control.jar compare examples/account 'urn:mc:vocab#Account' urn:demo:publish
```

A product owner wants to require a verified identity before publication. Would changing the definition of Account also affect people who only read or draft content?

- The first scope reaches private reading, drafting and publication. Follow the drafting dependency to a review that may need another look.
- The second starts at publication. It reaches the editor and import job. Only the editor has an observed result. The publishing team owns the import gap.
- A bank account has the same label and a different identifier. It appears in neither scope.

The example contains fictional observations. The comparison identifies potential impact. It cannot prove that access will change or that a test passed for a hypothetical edit.

## Inspect one concept

```sh
java -jar target/mission-control/mission-control.jar impact examples/account Account
```

This intentionally exits with status 2 and lists both definitions. Choose one IRI for an unambiguous report. Append `--json` to either command for machine-readable output.

```sh
java -jar target/mission-control/mission-control.jar impact examples/account 'urn:bank:Account' --json
```

Read the [workspace and query contract](docs/impact.md), the [portable journey cases](src/test/resources/features/impact.feature) and the [capability inventory](docs/port.md). No MoonBit runtime, CI provider, hosted service, AI provider or software factory participates in either command.

## Build the documentation

Run `sbt laikaSite` from the repository root and open `target/docs/site/index.html`. Laika uses this page, the guides under `docs/`, and the linked Account examples.

## Show interface changes in pull requests

Changes to the terminal interface in `Main.scala` or `Render.scala`, site templates and web UI files trigger the check. Use a terminal screenshot for command help or report changes. Apply the `ui-change` label for a visible change outside the [configured paths](https://github.com/moonrockz/mission-control-scala/blob/main/.github/workflows/ui-screenshots.yaml).

Embed a current screenshot under `## Screenshots` in the PR description. Use sample data, descriptive alt text and a short explanation. Show before and after when a comparison helps. The [Moonbase rule](https://github.com/moonrockz/moonbase/blob/53d1c1c04eca37fd7ab0b8fbc9d7a7d351ea9fb9/kb/standards/ui-screenshots.md) checks for an embedded image. Reviewers verify that it loads and shows the change.
