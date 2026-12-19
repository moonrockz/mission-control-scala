# Mission Control Scala

[Read the guides](https://moonrockz.github.io/mission-control-scala/)

Explore the consequences of changing a requirement before editing it. This first JVM CLI traces explicitly declared dependencies in a local RDF workspace and compares the scope of two possible changes.

## Did Jo get help in time?

Harbor Desk is a fictional support service. Its Premium plan promises a reply
from a person within five minutes. Jo reports a missing lamp. A bot answers
in eight seconds. A person joins the chat and replies seven minutes after
Jo's first message. The dashboard looks good, but Jo waited two minutes
longer than promised.

Maya, the product owner, wants to know which measure the team should use
to check that promise. Compare the two definitions before changing the report.

With a JDK, Git and sbt 2, run the following from the repository root. The first build fetches the pinned [RDF Scala](https://github.com/moonrockz/rdf-scala) source revision and downloads dependencies. The staged CLI works offline with a JVM alone. Keep the JAR and its adjacent `lib/` folder together.

```sh
sbt test
sbt stage
java -jar target/mission-control/mission-control.jar compare examples/harbor-desk 'First reply time' 'First human reply time'
```

- **First reply time** feeds the first reply report. Either a person or a bot can send that reply.
- **First human reply time** determines whether Harbor Desk kept its Premium promise. A person can use an AI draft. The reply counts when they send it.
- **Review the bot pilot** appears in both lists. Maya needs both measures to spot a fast greeting that hides a long wait.

Try comparing the senders. Which one reaches the Premium promise?

```sh
java -jar target/mission-control/mission-control.jar compare examples/harbor-desk 'Bot' 'Human agent'
```

Follow the paths from the [dictionary](examples/harbor-desk/.mission-control/dictionary/terms.ttl)
through the [chat dependencies](examples/harbor-desk/.mission-control/impact/live-chat.ttl).
Only the human agent reaches the promise. The CLI traces these links.
The times come from the story. The CLI reads no chat logs and runs no bot.

If your dictionary or knowledge base lives elsewhere, [select folders from
other checkouts](docs/impact.md#use-folders-from-other-checkouts). You can
keep the support team's terms and the suite's requirements in their own
repositories.

## Account regression example

Keep using this separate workspace to explore publishing rules and saved forecasts.

```sh
java -jar target/mission-control/mission-control.jar compare examples/account 'urn:mc:vocab#Account' urn:demo:publish
```

A product owner wants to require a verified identity before publication. Would changing the definition of Account also affect people who only read or draft content?

- The first scope reaches private reading, drafting and publication. Follow the drafting dependency to a review that may need another look.
- The second starts at publication. It reaches the editor and import job. Only the editor has an observed result. The publishing team owns the import gap.
- A bank account has the same label and a different identifier. It appears in neither scope.

The example contains fictional observations. The comparison identifies potential impact. It cannot prove that access will change or that a test passed for a hypothetical edit.

## Compare two proposed rules

Run the staged CLI against the two scenarios in the example.

```sh
java -jar target/mission-control/mission-control.jar plan examples/account \
  examples/account/scenarios/all-accounts.yaml \
  examples/account/scenarios/publishing-only.yaml
```

The account-wide rule conflicts with private reading and saving drafts.
The publishing-only rule preserves both. Each forecast requires both
publishing routes to check identity. The baseline still has no result for
the import job. [Follow the paths and try a different rule](docs/planning.md).

Read the [baseline scorecards](docs/planning.md#read-the-baseline-scorecards) to find missing results.
Look under **Prior evidence** to [see which results still apply](docs/planning.md#decide-which-results-still-apply).
The drafting review still applies to the publishing-only proposal. Both
alternatives preserve the independent check that reopening a draft keeps
its text. The local assessment grants no approval.

## Revisit a saved comparison

Use [save and reopen](docs/planning.md#keep-the-original-forecast) to
keep both forecasts in a separate local directory. Reassess them against
new results and inspect the original gap, a failed check and a successful
retry independently. The ordinary `plan` command leaves no history.

[Follow the import gap](docs/planning.md#find-who-investigates-the-gap)
to the people who can investigate and decide. Preview a newer result
without losing your place in the saved comparison.

## Trace a suite requirement

Which checks should you revisit if you change `impact-3`? With a local
[Mission Control Suite](https://github.com/moonrockz/mission-control-suite)
checkout beside this one, run the staged CLI from the repository root.

```sh
java -jar target/mission-control/mission-control.jar impact ../mission-control-suite impact-3
```

Follow the two paths in the [requirement map](https://github.com/moonrockz/mission-control-suite/blob/ccdcb0da100712b239710f0e462b3b39830f0fa8/kb/requirements/requirement-impact-map.md).

| Product requirement | Engineering requirement | Planned check |
| --- | --- | --- |
| impact-3 | impact-eng-3 | Case 3, challenge reuse |
| impact-3 | impact-eng-4 | Case 4, inspect the scorecards |

Both cases are plans. Neither row tells you whether a check ran. Try
`catalog-1` in place of `impact-3` to see a separate implementation claim,
the revision it covers and its limits. Use the [workspace and output reference](docs/reference.md)
to diagnose an unknown identifier or a broken relationship.

## Inspect one concept

```sh
java -jar target/mission-control/mission-control.jar impact examples/account Account
```

This intentionally exits with status 2 and lists both definitions. Choose one IRI for an unambiguous report. Append `--json` to either command for machine-readable output.

```sh
java -jar target/mission-control/mission-control.jar impact examples/account 'urn:bank:Account' --json
```

Read the [impact guide](docs/impact.md), the [workspace and output reference](docs/reference.md), the [portable journey cases](src/test/resources/features/impact.feature) and the [capability inventory](docs/port.md). No MoonBit runtime, CI provider, hosted service, AI provider or software factory participates in either command.

## Build the documentation

Run `sbt laikaSite` from the repository root and open `target/docs/site/index.html`. Laika uses this page, the guides under `docs/`, and the linked Harbor Desk and Account examples.

## Show interface changes in pull requests

Changes to the terminal interface in `Main.scala` or `Render.scala`, site templates and web UI files trigger the check. Use a terminal screenshot for command help or report changes. Apply the `ui-change` label for a visible change outside the [configured paths](https://github.com/moonrockz/mission-control-scala/blob/main/.github/workflows/ui-screenshots.yaml).

Embed a current screenshot under `## Screenshots` in the PR description. Use sample data, descriptive alt text and a short explanation. Show before and after when a comparison helps. The [Moonbase rule](https://github.com/moonrockz/moonbase/blob/53d1c1c04eca37fd7ab0b8fbc9d7a7d351ea9fb9/kb/standards/ui-screenshots.md) checks for an embedded image. Reviewers verify that it loads and shows the change.
