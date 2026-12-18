# Workspace formats and CLI output

Reference for the files, vocabulary fields, Markdown requirement maps, JSON output, and exit codes used by offline impact queries.

## Workspace layout

The CLI reads local files recursively under `.mission-control/dictionary/`, `.mission-control/impact/`, and `kb/` (or any folders passed with `--dictionary` and `--kb`).

> **Warning — use trusted local workspaces only:** Every selected `.ttl` file contributes to the in-memory graph, and the CLI reports local assertions without authenticating their producer. The loader never contacts the network and rejects symbolic links inside selected folders.

## Data dictionary and impact files

Place term definitions under `.mission-control/dictionary/*.ttl` and explicit dependencies, routes, and RACI assignments under `.mission-control/impact/*.ttl`.

Here is a minimal working example from [Harbor Desk](../examples/harbor-desk/.mission-control/impact/live-chat.ttl):

```turtle
@prefix hd: <https://moonrockz.github.io/examples/harbor-desk#> .
@prefix mc: <https://moonrockz.github.io/mission-control#> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .

hd:firstHumanReplyTime mc:depends-on hd:HumanAgent .

hd:premiumPromise rdfs:label "A person replies within five minutes on Premium" ;
    mc:depends-on hd:firstHumanReplyTime .
```

The [Account dictionary](../examples/account/.mission-control/dictionary/terms.ttl) and [publishing graph](../examples/account/.mission-control/impact/publishing.ttl) show a fuller example with roles, routes, and observations.

### Supported vocabulary fields

In the table below, `mc:` expands to `https://moonrockz.github.io/mission-control#`. The suite defines `depends-on`; the remaining `mc:` fields are experimental Scala inputs and carry no approval authority.

| Field | Purpose |
| --- | --- |
| `skos:prefLabel`, `rdfs:label` | Display name and exact, case-sensitive lookup. Prefer a full identifier in automation. |
| `skos:definition`, `rdfs:comment` | Definition shown when choosing between terms that share a label. |
| `mc:depends-on` | Declares that the subject depends on the object. Queries follow this edge in reverse. |
| `mc:source` | Source document reference shown in reports (for example, a file path and requirement ID). |
| `mc:review` | Review to reconsider if the queried input changes. |
| `mc:responsible`, `mc:accountable`, `mc:consulted`, `mc:informed` | RACI role assignments. Empty lists mean no assignment was supplied. |
| `rdf:type mc:PublishingRoute` | Marks a route included in baseline coverage counts. |
| `mc:outcome` | Current check observation: `"passed"` or `"failed"`. A plan alone supplies no outcome. |
| `mc:revision` | Revision identifier tied to an observation or review. |
| `mc:evidence` | Evidence reference tied to an observation (reported as declared, never fetched). |
| `mc:unresolvedTerm` | Records a missing concept binding so it stays visible even if disconnected. |

- **Inheritance:** Subproperties of `mc:depends-on` and subclasses of `mc:PublishingRoute` inherit their behavior transitively. Other RDF reasoning is outside this reader.
- **Explicit gaps:** A dangling dependency or declared `mc:unresolvedTerm` is reported as a workspace gap. Absent edges are never inferred.

## Requirement maps

To trace Markdown requirements without writing Turtle by hand, add a `Requirement map` document under `kb/`:

```markdown
---
type: Requirement map
---
# Impact requirement map

## Relationships

| Source | Relation | Target |
| --- | --- | --- |
| [impact-eng-3](requirement-impact-erd.md) | refines | [impact-3](requirement-impact.md) |
| [Case 3, challenge reuse](requirement-impact-tests.md) | verifies | [impact-eng-3](requirement-impact-erd.md) |
```

Each `Source` and `Target` cell must be one labeled relative Markdown link inside the same knowledge base. Prose mentions and examples inside code fences create no edges.

### Supported map relations

| Relation | Required source | What you can conclude |
| --- | --- | --- |
| `refines` | Requirement | The source adds detail to the target. |
| `depends-on` | Requirement | The target is a prerequisite. |
| `verifies` | Numbered case under `## Cases` in a Test Plan (`Case 3` or `Description, case 3`) | Someone planned a check (not that it ran). |
| `satisfies` | Implementation evidence with `revision` and `evidence_ref` | A claim exists for that revision; review its limits before relying on it. |

- **Target matching:** The reader recognizes functional and non-functional requirement headings, three-column (`ID`, `Type`, `Requirement`) tables under `## Requirements` in a PRD or ERD, and dedicated `Requirement` documents that declare `id`.
- **Custom relations:** Each relation must be declared as a property under `https://moonrockz.github.io/mission-control#`, or inherit from one via a dictionary subproperty.
- **Validation errors:** A missing document, unknown requirement, ambiguous relation, or invalid endpoint stops the query and reports the map file and row number.

> **Note:** Mapped identifiers are derived from the document's relative path and link label under `https://moonrockz.github.io/mission-control/workspace/`. Moving a Markdown document or renaming a mapped heading changes its identifier.

## JSON output and exit codes

Append `--json` to `impact` or `compare` for machine-readable output using schema `https://moonrockz.github.io/schemas/mission-control/impact/1`:

```json
{
  "schema": "https://moonrockz.github.io/schemas/mission-control/impact/1",
  "baseline": "sha256:e52fda6c...",
  "reports": [
    {
      "root": {
        "id": "https://moonrockz.github.io/examples/harbor-desk#firstHumanReplyTime",
        "label": "First human reply time",
        "roles": { "Responsible": [], "Accountable": [], "Consulted": [], "Informed": [] },
        "observation": null
      },
      "dependents": [
        {
          "id": "https://moonrockz.github.io/examples/harbor-desk#premiumPromise",
          "label": "A person replies within five minutes on Premium",
          "path": [
            {
              "subject": "...#premiumPromise",
              "predicate": "https://moonrockz.github.io/mission-control#depends-on",
              "prerequisite": "...#firstHumanReplyTime",
              "source": ".mission-control/impact/live-chat.ttl"
            }
          ]
        }
      ],
      "baselineRoutes": { "total": 0, "observed": 0, "passed": 0 }
    }
  ],
  "difference": null,
  "workspaceGaps": []
}
```

### Key JSON fields

| Field | Meaning |
| --- | --- |
| `baseline` | SHA-256 digest of all contributing dictionary, impact, and mapped KB files in deterministic relative path order. |
| `reports` | One report for `impact`, or two in argument order for `compare`. |
| `reports[].dependents[].path` | Shortest breadth-first path from the queried concept to each dependent, preserving each edge's subject, predicate, prerequisite, and source file. |
| `trace` | Present on mapped Markdown subjects with `kind` (`requirement`, `plannedCheck`, or `implementationClaim`), plus `revision`, `evidenceRef`, and `limits` on claims. Map rows alone always leave `observation` null. |
| `baselineRoutes` | Counts distinct `mc:PublishingRoute` nodes in scope (including the root). A failure increments `observed` without incrementing `passed`; absent results remain unknown. |
| `difference` | For `compare`, lists both roots and the identifiers unique to each scope. `null` for `impact`. |
| `workspaceGaps` | All unresolved dependencies and `mc:unresolvedTerm` entries anywhere in the loaded graph. |

### Exit codes

| Exit code | Meaning |
| --- | --- |
| `0` | Query succeeded (even when `workspaceGaps` is non-empty). |
| `1` | Unreadable file, symlink, concurrent edit during read, or invalid workspace input. |
| `2` | Invalid CLI arguments, ambiguous label, or unknown concept. |

> **Note:** Errors are written to standard error. To detect ordinary concurrent edits, the reader re-checks the baseline digest after loading inputs and fails with exit code `1` if any contributing file changed mid-read (though this is not an atomic filesystem snapshot).

## Upgrading from the initial CLI

Moonrockz schemas, knowledge resources, and identifiers now use `https://moonrockz.github.io/`.

- **Existing workspaces:** Update the host of Moonrockz identifiers to `moonrockz.github.io` while keeping their paths and fragments intact.
- **Migrate together:** Update your data dictionary, impact graph, and artifact references in one step before comparing old and new reports.
- **Unchanged intrinsic IDs:** Intrinsic identifiers such as `urn:mc:vocab#Account` keep their original identities.

## Next steps

- Run queries and add folders from other checkouts in [Trace impact across local folders](impact.md).
- Compare proposed requirement rules and declare prior evidence in [Compare two verification rules](planning.md).
- Review current JVM implementation coverage in the [Scala capability inventory](port.md).
