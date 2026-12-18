# Offline impact query

Trace explicit dependencies and compare two starting points without editing the workspace.

Use `https://moonrockz.github.io/` for Moonrockz schemas, knowledge resources and IRIs. For workspaces created with the initial CLI, change the host of Moonrockz RDF identifiers to `moonrockz.github.io` while preserving paths and fragments. Migrate the dictionary, impact graph and artifact references together before comparing results. The updated reports use the HTTPS schema identifier below. Existing intrinsic identifiers such as `urn:mc:vocab#Account` keep their original identities.

## Inputs

Place local Turtle files under `.mission-control/dictionary/` and `.mission-control/impact/` in a trusted workspace. The loader recursively reads files ending in `.ttl` and rejects symbolic links beneath those directories. Use stable IRIs for subjects. The CLI never resolves IRIs over the network. Each query loads the complete graph in memory.

The [dictionary](../examples/account/.mission-control/dictionary/terms.ttl) and [publishing graph](../examples/account/.mission-control/impact/publishing.ttl) form a complete example. The publishing graph includes a local copy of the intrinsic Mission Control Account definition for the standalone JVM reader. The Account example has no Markdown relationship map. Its prose gives context and the Turtle files supply its dependencies.

The following table uses `mc:` for `https://moonrockz.github.io/mission-control#`. The suite supplies `depends-on`. The extra fields below are experimental Scala inputs. They carry no authority to approve work.

| Field | Interpretation |
| --- | --- |
| `skos:prefLabel` or `rdfs:label` | Display name and exact, case-sensitive lookup. Prefer a full IRI in automation. |
| `skos:definition` or `rdfs:comment` | Context shown when choosing an identifier. |
| `mc:depends-on` | The subject depends on the object IRI. A query follows this edge in reverse. |
| `mc:source` | Source reference for display. The example uses the document path followed by a requirement ID. |
| `mc:review` | IRI of a review to reconsider if the input changes. |
| `mc:responsible`, `mc:accountable`, `mc:consulted`, `mc:informed` | RACI assignments by IRI. Empty lists mean no assignment supplied. |
| `rdf:type mc:PublishingRoute` | A route included in baseline coverage. |
| `mc:outcome`, `mc:revision`, `mc:evidence` | A current observation is either `"passed"` or `"failed"` with a revision and evidence IRI. A plan alone supplies no outcome. The CLI reports assertions from the workspace without authenticating their producer. |
| `mc:unresolvedTerm` | Mark a missing concept binding so it stays visible even if the node is disconnected. |

Subproperties of the dependency relation and subclasses of the route class inherit their behavior transitively. Other RDF reasoning is outside this reader. A dangling dependency or a declared unresolved term is a workspace gap. Absent edges cannot be inferred.

## Read a requirement map

The CLI scans UTF-8 Markdown under `kb/` for YAML front matter with
`type: Requirement map`. A `## Relationships` section supplies a table with
`Source`, `Relation` and `Target` columns. Each endpoint must be one labeled
relative Markdown link inside the captured knowledge base. The reader never
follows external links. Symbolic links are rejected.

Each target must name a requirement. The reader recognizes functional and
non-functional requirement headings or three-column ID, type and requirement
tables under `## Requirements` in a PRD or ERD. A dedicated `Requirement`
document declares its own `id`. Only endpoints of explicit map rows enter
the graph. Prose mentions and examples in code fences create no edges.

| Relation | Required source | What you can conclude |
| --- | --- | --- |
| `refines` | Requirement | The source gives more detail about the target. |
| `depends-on` | Requirement | The target is a prerequisite. |
| `verifies` | A numbered case under `## Cases` in a Test Plan, labeled `Case 3` or `Description, case 3` | Someone planned a check. |
| `satisfies` | Implementation evidence with `revision` and `evidence_ref` | A claim exists for that revision. Review its limits before relying on it. |

Declare each relation as an RDF property under the dictionary namespace
`https://moonrockz.github.io/mission-control#`. A dictionary subproperty can
inherit one of these meanings. A missing document, unknown requirement,
ambiguous relation or invalid endpoint stops the query. Check the map path
and row number in the error. If a label matches multiple documents, repeat
the query with one of the listed IRIs.

The JVM reader converts Turtle through RDF4J and projects the map rows into
the same immutable RDF Scala dataset. Each input graph retains its relative
source path. Mapped identifiers combine the document path and encoded label
under `https://moonrockz.github.io/mission-control/workspace/`. They are local
to the workspace. Moving a document or renaming an endpoint changes its IRI.

## Output

`impact WORKSPACE ROOT` produces one report. `compare WORKSPACE FIRST SECOND` produces two against the same graph. Add `--json` for schema `https://moonrockz.github.io/schemas/mission-control/impact/1`. The reports follow argument order.

- `baseline` is a SHA-256 digest of the relative names and bytes of the input files, each prefixed by a four-byte big-endian length. The loader reads dictionary files first, then impact files, then maps and their linked documents, each group in relative path order. Unrelated Markdown stays out of the digest. It rejects a changed digest on a second read. This detects ordinary concurrent edits but cannot guarantee an atomic filesystem snapshot.
- Each report has a root and one entry per reachable dependent. A breadth-first traversal chooses one shortest explanation, ordering competing edges by subject, predicate and file. Each JSON path runs from the queried prerequisite toward its dependents. Each step preserves the original subject, predicate, prerequisite and source file.
- A mapped subject adds `trace.kind` with `requirement`, `plannedCheck` or `implementationClaim`. A claim includes `revision`, `evidenceRef` and any `limits`. Map rows alone always leave `observation` null.
- `baselineRoutes` counts distinct routes in that scope, including the root. A failure increases the observed count and leaves the passed count unchanged. No result means unknown.
- `difference` includes the roots in each set and lists the IRIs unique to each scope. It is null for a single query. `workspaceGaps` includes unresolved relationships anywhere in the loaded graph.
- A successful analysis exits 0, even with gaps. Invalid input data or unreadable files exit 1. Invalid arguments, ambiguous labels and unknown subjects exit 2. Errors go to standard error. The CLI writes no workspace data.

The `compare` command varies the starting subject. Use [planning scenarios](planning.md) to predict the effects of requiring a condition at different points. [Save both forecasts](planning.md#keep-the-original-forecast) to compare later results. Automatic review reuse remains future work.

## Next steps

[Compare two scopes](../README.md) or review the [capability inventory](port.md).
