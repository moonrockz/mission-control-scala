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

## Inspect the revisions

Append `--json` for the `https://moonrockz.github.io/schemas/mission-control/plan/1`
report. Match each prediction to its baseline check by IRI. The baseline
contains observations, roles, gaps and paths from the scope. Each forecast
has its own edit, assumptions and paths from the edited subject.

The CLI hashes each YAML file separately with SHA-256. Even a formatting
change creates a new revision. The [workspace digest](impact.md) includes
local edits to its inputs. The reader checks both scenarios again after
loading the workspace. Retry if the files changed during capture. This
check cannot guarantee an atomic filesystem snapshot.

Build cost remains unknown. The command neither saves a history nor makes
an approval or evidence reuse decision.

## Next steps

[Trace a requirement to its planned checks](../README.md#trace-a-suite-requirement)
or [inspect the current implementation limits](port.md).
