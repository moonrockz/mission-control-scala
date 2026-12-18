# Offline impact query

Use `https://moonrockz.github.io/` for Moonrockz schemas, knowledge resources and IRIs. For workspaces created with the initial CLI, change the host of Moonrockz RDF identifiers to `moonrockz.github.io` while preserving paths and fragments. Migrate the dictionary, impact graph and artifact references together before comparing results. The updated reports use the HTTPS schema identifier below. Existing intrinsic identifiers such as `urn:mc:vocab#Account` keep their original identities.

## Inputs

Place local Turtle files under `.mission-control/dictionary/` and `.mission-control/impact/` in a trusted workspace. The loader recursively reads files ending in `.ttl` and rejects symbolic links beneath those directories. Use stable IRIs for subjects. The CLI never resolves IRIs over the network. Each query loads the complete graph in memory.

The [dictionary](../examples/account/.mission-control/dictionary/terms.ttl) and [publishing graph](../examples/account/.mission-control/impact/publishing.ttl) form a complete example. The publishing graph includes a local copy of the intrinsic Mission Control Account definition for the standalone JVM reader. The Markdown files describe the example to people. Changes to Markdown alone do not update the graph. The RDF projection must be maintained explicitly in this version.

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

## Output

`impact WORKSPACE ROOT` produces one report. `compare WORKSPACE FIRST SECOND` produces two against the same graph. Add `--json` for schema `https://moonrockz.github.io/schemas/mission-control/impact/1`. The reports follow argument order.

- `baseline` is a SHA-256 digest of the relative names and bytes of the input Turtle files, each prefixed by a four-byte big-endian length. The loader reads dictionary files first, then impact files, each in relative path order. It rejects a changed digest on a second read. This detects ordinary concurrent edits but cannot guarantee an atomic filesystem snapshot.
- Each report has a root and one entry per reachable dependent. A breadth-first traversal chooses one shortest explanation, ordering competing edges by subject, predicate and file. Each JSON path runs from the queried prerequisite toward its dependents. Each step preserves the original subject, predicate, prerequisite and source file.
- `baselineRoutes` counts distinct routes in that scope, including the root. A failure increases the observed count and leaves the passed count unchanged. No result means unknown.
- `difference` includes the roots in each set and lists the IRIs unique to each scope. It is null for a single query. `workspaceGaps` includes unresolved relationships anywhere in the loaded graph.
- A successful analysis exits 0, even with gaps. Invalid input data or unreadable files exit 1. Invalid arguments, ambiguous labels and unknown subjects exit 2. Errors go to standard error. The CLI writes no workspace data.

This first comparison holds the graph constant and varies the starting subject. Saved forecasts, evaluation of proposed values, historical evidence replay and automatic review reuse are future work.
