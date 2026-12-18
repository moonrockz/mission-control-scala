# Design for live workspaces

**Intent for review.** The [capability inventory](port.md) tracks the
delivered Scala surface. The observer, shared server and migration steps
below are proposed. No existing user needs a second runtime to open a project.

## Keep a comparison open while files change

Maya is reviewing Harbor Desk's promise of a reply from a person. Sam edits
a term in a shared checkout. Maya wants to know what changed, keep her
place in the comparison and return to the saved forecast later.

1. Start with the [same named folders](impact.md#use-folders-from-other-checkouts)
   already available to the CLI. Show which workspace, sources and revision
   the current result describes.
2. Observe local changes, including saves by an editor, a Git checkout and
   an external tool. Group bursts into one consistent read. Recheck path
   boundaries when folders move or a file becomes a symlink.
3. Update affected terms, supporting paths and evidence. Keep the selection
   and unsaved edits. Mark earlier results stale until the new read succeeds.
4. If the checkout is incomplete or unavailable, keep the last good view
   visibly dated. Explain the failed source. Reconcile from disk on
   reconnection, event loss or a watcher overflow.
5. Reassess a saved forecast explicitly. Never rewrite the original
   forecast, its evidence or the policy that applied when it was saved.

Start with a local read-only observer. File notifications are hints.
Use a fresh read to establish content. A rename without a semantic change
may still change a document identity. Preserve each source's documented
identity rules. Remote synchronization is a separate decision.

## Keep MoonBit and Scala usable together

**Direction.** Support direct Scala development. The JVM server is a
useful first candidate. A hybrid with a MoonBit client and a fully Scala
frontend and backend both remain possible. Compare enterprise deployment
and control requirements with browser and Wasm needs before choosing an end
state. Avoid requiring a rewrite or feature parity before anyone benefits.

| Step | Read behavior | Authority |
| --- | --- | --- |
| Existing client | MoonBit alone | Existing owner |
| Compare | Run the same read in Scala and compare normalized outputs | Existing owner, no side effects in the second reader |
| Opt in | Route one capability to Scala after a capability handshake | One named writer per resource |
| Prefer or revert | Use a compatible implementation and show fallback | Fence the previous writer before transferring ownership |

**Suggested boundary.** Agree on a small versioned exchange for snapshot,
change notice, resynchronization and unavailable source. Include the
workspace identity, source, baseline, resulting revision, affected IDs and
correlation ID. Reject incompatible versions or stale events. Redact private
paths outside the permitted workspace. Avoid coupling interoperability to
identical application version strings.

Replay duplicate, reordered and missing events before making this a default.
A client that cannot establish freshness must resynchronize. Compare the
same fixtures with the original standalone CLI. Never mirror an approval,
write, workflow transition, notification or publication during shadow reads.

## Runtime choices

Keep the model portable and the shell replaceable. Prefer Moon-Lander Scala
and Kyo for hosting, lifecycle, cancellation and authorization. First
measure whether per-workspace serialization simplifies observation. A plain
local worker is a useful baseline.

- **Typed actors** own message handling, supervision and lifecycle.
- **Virtual actors** add logical identity, routing, activation and idle
  retirement on the same runtime. Test two simultaneous requests for one
  identity and unrelated work in another workspace.
- **Event-sourced actors** add replay and expected-version writes when
  history matters. Ephemeral observation does not need a journal.

Use common behavioral tests across implementations. No mandatory Pekko
dependency or distributed placement. Check the current Moon-Lander work
before proposing a new API. Keep an actor implementation out of the
product until a consumer proves the need.

## First handoffs

**L1 · Scala workspace maintainer.** Design an offline fixture and a local
observer for the named-folder example. Simulate atomic save, delete, rename,
two quick edits, temporary invalid input, overflow, reconnect and shutdown.
Compare with a fresh CLI read after each settled edit. Record latency,
duplicate work and stale results. The CLI must still work on its own.

**L2 · Mission Control client maintainer, after L1.** Agree the smallest
exchange both sides can read. Drive one read-only view from the fixture.
Verify selection survives a refresh, an unavailable source stays visible,
a late response cannot replace newer state, and the user can turn Scala
off. Coordinate with the Scala maintainer before changing the exchange.
