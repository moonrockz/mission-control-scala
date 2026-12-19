# Compare two verification rules

Find out whether requiring a verified identity would affect people who only
read or save drafts. The example compares two proposed rules against the
same local facts. You can explore both without changing the workspace or
calling a service.

## Start with the publishing requirement

[Build the CLI](../README.md) and run this command from the repository root.

```sh
java -jar target/mission-control/mission-control.jar plan examples/account \
  examples/account/scenarios/all-accounts.yaml \
  examples/account/scenarios/publishing-only.yaml
```

Read the baseline first. The Account definition allows an unverified user.
The editor has a passing result at the fictional revision `sample-1`.
The import job has no observed result. The publishing team investigates
that gap and the product owner decides what to do.

| Activity | [All accounts](../examples/account/scenarios/all-accounts.yaml) | [Publishing only](../examples/account/scenarios/publishing-only.yaml) |
| --- | --- | --- |
| Read private posts | Conflict | Preserved |
| Save drafts | Conflict | Preserved |
| Publish through the editor | Required | Required |
| Publish through the import job | Required | Required |

Follow the arrows from the changed subject to each dependent. The drafting
rule depends on the Mission Control Account. No path leads from publication
to drafting. Changing the shared Account definition puts the drafting review
in scope for reassessment. Changing publication alone leaves its scope intact.
The bank account has a different IRI and no dependency on this Account.

**Required** predicts where the rule would apply. Only baseline observations
describe earlier checks. To know whether the import job enforces the new rule,
you still need a result for that route and those inputs.

## Read the baseline scorecards

The sample starts with **4/4 checks linked to a defined scope** and
**1/2 publishing routes observed**. The missing import result stays
visible in the combined assessment.

- **Domain clarity** counts declared checks with a dependency path to the
  identified scope and a nonempty scope definition. An unresolved link
  on the path leaves a gap. You still decide whether the wording is clear.
- **Verification** counts distinct routes. A failure contributes an
  observation and leaves the check unmet. A retry replaces the result
  for that route in the new baseline. The route total stays the same.
- **Applicable** counts results whose inputs and producer meet the local
  evidence rules for this baseline. A result can be applicable and failing.
  The proposals have their own assessments below the baseline.

Read `baseline.scorecards` in the JSON report. Use the subject IRI on each
finding to locate its path and source in `baseline.checks`. The verification
findings include the evidence reference, revision and reasons. A saved
comparison retains its rubric and findings. Older records without these
scorecards return `null`.

The combined assessment lists open issues. It gives no overall grade or
permission to proceed. The fictional retry later in this guide supplies
a result without producer details, so you will see two passes with only
one result confirmed applicable.

## Decide which results still apply

Read **Prior evidence** under each forecast. For the sample proposals,
the earlier drafting review depends on what Account means. The independent
text check only covers reopening a saved draft.

| Earlier result | All accounts | Publishing only |
| --- | --- | --- |
| Review of drafting permissions | Reassess | Applies |
| Editor pass | Reassess | Reassess |
| Import check | Missing | Missing |
| Draft text preserved | Applies | Applies |

**Applies** means the declared inputs match, the proposed edit leaves them
alone and the local policy accepts the producer for that subject.
**Reassess** names a change or a producer the policy no longer accepts.
**Missing** means there is no prior result. **Unknown** identifies a gap
such as an absent policy or an unresolved dependency.

An earlier failure can still describe the same inputs. Read its outcome
separately. The route counts describe observations in the baseline. They
cannot establish that a proposal will work. A review can stay in the same
scope and still need repeating if the reviewer loses authority.

## Try a change to the review

Use a disposable copy of the example. Run the comparison again after
each of the following edits.

1. Change the Account definition in the
   [publishing graph](../examples/account/.mission-control/impact/publishing.ttl).
   Keep the identifier. The publishing-only proposal now flags the review
   because the meaning of Account changed. The text check still applies.
2. Restore the definition. In the [evidence file](../examples/account/.mission-control/impact/evidence.ttl),
   change only the drafting rule's `mc:acceptsProducer` from `demo:reviewer`
   to `demo:other`. The review now needs repeating because of policy.
   The recorded inputs still match.

Add `--json` to inspect each forecast's `assessments`. Follow the
`reference`, `producer`, `acceptedProducers` and `reasons`. The `inputs`
array compares recorded and current digests by subject IRI. The proposal's
effect appears in the reasons. The `reviewImpact` field in a prediction
only describes the proposed rule's effect on the review scope.

## Try a narrower rule

Save this YAML as `editor.yaml` outside the workspace.

```yaml
id: editor-only
assumptions:
  - The editor can enforce verification independently.
require: urn:demo:verifiedIdentity
at: urn:demo:editor
```

Replace the second scenario path in the command with the path to your file.
The editor now shows `Required` and the import job shows `Unchanged`.
This alternative leaves a route outside the proposed rule.

Give each file a distinct ID and at least one assumption. Use the same
condition IRI in both files. The `at` IRI selects where to add it.
Assumptions explain the choice to a reader. The CLI evaluates the structured
edit only. It rejects labels, unknown subjects, targets outside the scope
and conditions already required at that target.

## Explain a gap

The [planning facts](../examples/account/.mission-control/impact/planning.ttl)
use experimental properties under `https://moonrockz.github.io/mission-control#`.
The [publishing graph](../examples/account/.mission-control/impact/publishing.ttl)
supplies dependencies, roles and observations.

- A condition names one `scope` and lists the expected `accessRule` and
  `route` resources. The forecast covers this list. Check it for omissions.
- An access rule declares the condition it `allowsWithout` and can name an
  `actor`. An existing obligation uses `requires`. Each proposal adds one
  obligation in memory. Only `depends-on` and its subproperties propagate it.
- A missing rule, missing path, unresolved reference or contradictory
  permission can leave a check `Unknown`. Inspect the baseline gap and fix
  the source before relying on that prediction. Unrelated paths remain usable.

## Declare prior evidence

To let `plan` evaluate whether earlier reviews and checks still apply, add local evidence assertions under `.mission-control/impact/` (see [evidence.ttl](../examples/account/.mission-control/impact/evidence.ttl)). Existing workspaces work without them; missing details simply leave applicability `Unknown`.

```turtle
@prefix mc: <https://moonrockz.github.io/mission-control#> .
@prefix demo: <urn:demo:> .

# Local planning policy: who is accepted to vouch for this check
demo:draft mc:acceptsProducer demo:reviewer .

# Recorded review tied to the input digests captured when it ran
demo:draft-review mc:forSubject demo:draft ;
    mc:revision "sample-1" ;
    mc:producer demo:reviewer ;
    mc:recordedInput demo:draft-input, demo:account-input .

demo:draft-input mc:subject demo:draft ;
    mc:digest "sha256:5a122588..." .
```

| Field | Where it goes | Purpose |
| --- | --- | --- |
| `mc:acceptsProducer` | Subject of the claim | Producer accepted for that claim in local planning. Removing all values leaves the policy `Unknown`. |
| `mc:forSubject`, `mc:producer`, `mc:recordedInput` | Review or check evidence record | Links an earlier result to its target, producer, and captured input digests. |
| `mc:subject`, `mc:digest` | Each recorded input node | Pairs an input subject with the `current` digest recorded when the result was obtained. |
| `mc:relatedCheck` | Condition node | Includes an independent check (such as text preservation) without adding a publishing route. |

The planner compares the claim subject, all declared `depends-on` prerequisites (including subproperties), and the condition on access rules and publishing routes. If a proposed requirement or workspace edit changes any of those inputs, the earlier result is marked `Reassess`.

Input digests are computed from the distinct RDF assertions for each subject, so file order, prefix spelling, `mc:acceptsProducer`, and membership lists (`relatedCheck`, `accessRule`, `route`) do not change a digest. Reopening a saved history from before this feature returns an empty assessment list rather than fabricating conclusions.

> **Warning — keep historical digests with their original result:** Copying today's `current` digests onto an old result hides changes. Local evidence declarations are not authenticated — the planner cannot discover undeclared inputs, verify external files behind source links, approve decisions, or skip CI jobs.

## Inspect the revisions

Append `--json` for the `https://moonrockz.github.io/schemas/mission-control/plan/1`
report. Match each prediction to its baseline check by IRI. The baseline
contains observations, roles, gaps and paths from the scope. Each forecast
has its own edit, assumptions and paths from the edited subject.

The CLI hashes each YAML file separately with SHA-256. Even a formatting
change creates a new revision. The [workspace digest](reference.md#json-output-and-exit-codes) includes
local edits to its inputs. The reader checks both scenarios again after
loading the workspace. Retry if the files changed during capture. This
check cannot guarantee an atomic filesystem snapshot.

Build cost remains unknown. The CLI makes no approval or evidence reuse decision.

## Keep the original forecast

Use `plan` to explore freely. To keep a comparison, give `save` a new
directory outside the workspace. Its parent must already exist. The example
below uses a disposable copy so you can change the fictional results safely.

```sh
demo=$(mktemp -d)
cp -R examples/account "$demo/work"
jar=target/mission-control/mission-control.jar
java -jar "$jar" save "$demo/work" \
  "$demo/work/scenarios/all-accounts.yaml" \
  "$demo/work/scenarios/publishing-only.yaml" "$demo/history"
java -jar "$jar" reopen "$demo/history" 1
```

Version 1 has one observed route and one pass. The import job still has
no result. You can close the CLI, edit the YAML files or move the workspace.
Reopening needs only the saved directory. Omit the number for the latest
version. A different pair of proposals needs its own directory.

## Find who investigates the gap

Use the saved history from the previous step. The number selects a version
and the full check IRI selects the gap. Keep both in the command so a
newer result cannot move your selection.

```sh
java -jar "$jar" gap "$demo/history" 1 urn:demo:import
java -jar "$jar" gap "$demo/history" 1 urn:demo:import --compare
```

The first command shows the missing result and both proposals. Each RACI
assignment lists the file that declared it. The rule reference points to
the subject of the check. A vacant role reads `unassigned`. If an older
record has an assignee without a saved source, it reads `source unavailable`.

| Role | Who | What they do |
| --- | --- | --- |
| Responsible | Publishing team | Investigate the missing import check |
| Accountable | Product owner | Decide how to proceed |
| Consulted | Support | Advise on the effects on users |
| Informed | Authors | Receive the outcome |

The second command restores the full comparison. A `>` marks the selected
check in the baseline and both forecasts. The CLI sends no messages and
grants no authority. You can inspect a missing or failed route result or
an unresolved baseline rule.

### Check for a newer result

Repeat this command after changing the disposable copy in the next section.

```sh
java -jar "$jar" gap "$demo/history" 1 urn:demo:import --workspace "$demo/work" --compare
```

The preview uses the saved proposals against the current workspace. It
reports any new result, changed assignments or removal from scope while
keeping version 1 selected. An unavailable workspace leaves the saved
comparison readable. Only `reassess` records the update.

Omit `--workspace` to inspect the history alone. If it contains a newer
version, the CLI shows the latest status alongside the original gap.
Pass `--json` for the selected IRI, assignments, sources and notices, and
add `--compare` to include the full saved plan.

## Compare a failure with a retry

In the same shell, add a fictional failed import check to the copy and
reassess the saved proposals.

```sh
rules="$demo/work/.mission-control/impact/publishing.ttl"
cp "$rules" "$demo/original.ttl"
cat >> "$rules" <<'TTL'

demo:import mc:outcome "failed" ;
    mc:revision "sample-2" ; mc:evidence demo:failure .
TTL
java -jar "$jar" reassess "$demo/work" "$demo/history"
```

Version 2 shows **2/2 observed, 1 passed**. Both routes have results.
Only the editor passed. Replace the failure in the copy with a passing retry
for the same revision.

```sh
cp "$demo/original.ttl" "$rules"
cat >> "$rules" <<'TTL'

demo:import mc:outcome "passed" ;
    mc:revision "sample-2" ; mc:evidence demo:retry .
TTL
java -jar "$jar" reassess "$demo/work" "$demo/history"
java -jar "$jar" history "$demo/history"
java -jar "$jar" reopen "$demo/history" 2 --json
```

Version 3 shows two passes. Version 2 still names the failed attempt.
Restore the original Turtle file and reassess again to see the previous
evidence marked unavailable in the new comparison. The CLI only compares
declared observations. It never fetches an evidence IRI or checks whether
a referenced file still exists.

## Understand the saved record

Reassessment reads the current workspace and uses the original scenario
IDs, edits and assumptions. If a proposed rule already applies, the forecast
shows its remaining effect. An unchanged baseline returns the latest version
without appending. If another writer wins, reopen and retry.

Add `--json` for the `https://moonrockz.github.io/schemas/mission-control/forecast-history/1`
report. Each entry in `versions` includes a number, baseline digest, route
counts and changes since the preceding version. A single-version command
also returns the full `plan` report.

Only `save` and `reassess` write planning events. Keep the entire
[Eventing](https://github.com/moonrockz/eventing-scala) JSONL directory
private. It contains the forecast details and references in recoverable
form. The CLI reads the full history into memory. Use small, trusted local
histories. An unreadable log stops replay. The CLI never repairs it automatically.

## Next steps

[Trace a requirement to its planned checks](../README.md#trace-a-suite-requirement)
or [inspect the current implementation limits](port.md).
