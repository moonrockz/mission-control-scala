# Trace impact across local folders

Find out which requirements, reports, and checks depend on a term before you change it — without modifying your workspace or calling any remote service.

## Quick start

Every workspace uses one standard folder layout:

```text
my-workspace/
├── .mission-control/
│   ├── dictionary/   # Shared domain terms (.ttl)
│   └── impact/       # Explicit dependencies, routes, and RACI (.ttl)
└── kb/               # Optional Markdown requirement maps
```

Run a single-concept query or compare two starting points side by side:

```sh
mission-control impact WORKSPACE CONCEPT [--json]
mission-control compare WORKSPACE FIRST SECOND [--json]
```

From the repository root, trace `First human reply time` in the [Harbor Desk](../README.md#did-jo-get-help-in-time) example:

```sh
java -jar target/mission-control/mission-control.jar impact examples/harbor-desk 'First human reply time'
```

Expected output:

```text
Baseline sha256:e52fda6c4ec794694bb0a326882e1e6f73086e7ea6fd8ef7a55158ee9d8dae18
Potential impact from explicit dependencies. Results describe the baseline.

First human reply time  <https://moonrockz.github.io/examples/harbor-desk#firstHumanReplyTime>
  Time from the customer's opening message to the first reply sent by a person. A bot reply or transfer never resets the clock.
  A person replies within five minutes on Premium  <https://moonrockz.github.io/examples/harbor-desk#premiumPromise>
    ...
  Review the bot pilot  <https://moonrockz.github.io/examples/harbor-desk#pilotReview>
    ...
```

The CLI follows only explicit relationships declared in your data dictionary, impact files, and requirement maps. It never edits your workspace or guesses missing links from free-form prose.

## Use folders from other checkouts

Keep the default layout when one team owns everything in a single repository. If another team maintains the shared data dictionary or product requirements in a separate checkout, point the CLI directly at those folders instead of copying files or creating symbolic links.

With the [Mission Control Suite](https://github.com/moonrockz/mission-control-suite) checked out next to this repository, query `impact-3` while Harbor Desk stays the active workspace:

```sh
java -jar target/mission-control/mission-control.jar impact examples/harbor-desk impact-3 \
  --dictionary suite=../mission-control-suite/.mission-control/dictionary \
  --kb suite=../mission-control-suite/kb
```

Expected output:

```text
Baseline sha256:70a81008368d180fb615246f5db28236fc8ab6920a744cc75d9451eac4bb6a6d
Potential impact from explicit dependencies. Results describe the baseline.

impact-3  <https://moonrockz.github.io/mission-control/workspace/sources/suite/kb/requirements/requirement-impact.md#impact-3>
  impact-eng-3  <...>
    impact-eng-3 refines impact-3  (sources/suite/kb/requirements/requirement-impact-map.md)
  impact-eng-4  <...>
    impact-eng-4 refines impact-3  (sources/suite/kb/requirements/requirement-impact-map.md)
  Case 3  <...>
    Case 3 verifies impact-eng-3  (sources/suite/kb/requirements/requirement-impact-map.md)
    Planned check. The plan records no observed outcome.
  Case 4  <...>
    ...
```

Adding the suite checkout makes its requirements queryable alongside Harbor Desk without creating artificial links between Jo's chat and the suite requirements. Append `--json` to see the resolved paths under `sources/suite/kb/requirements/`.

### Folder selection options

Run `mission-control compare --help` to check the options available in your installation.

![Terminal help for compare showing the dictionary, knowledge base and JSON options](compare-help.png)

| Option | What it does | Example |
| --- | --- | --- |
| `--dictionary NAME=DIR` | Add an external data dictionary folder (`.ttl` files) | `--dictionary suite=../suite/.mission-control/dictionary` |
| `--kb NAME=DIR` | Add an external knowledge base folder (Markdown maps) | `--kb suite=../suite/kb` |
| `--dictionary local=DIR` | Replace the workspace's default dictionary folder | `--dictionary local=../shared/dictionary` |
| `--kb local=DIR` | Replace the workspace's default `kb/` folder | `--kb local=../product/docs` |

- **Naming rule:** Start `NAME` with a lowercase letter and use only lowercase letters, digits, and hyphens. One name can identify one dictionary and one knowledge base.
- **Paths and quoting:** Relative paths start at your current working directory. Quote the entire `NAME=DIR` argument when a path contains spaces.
- **Read-only commands:** `reopen` and `history` read only saved forecast folders and do not take `--dictionary` or `--kb`.

> **Important:** Options such as `--dictionary`, `--kb`, and `--json` can appear in any order for a subcommand (run `<command> --help` for full syntax). Repeat your folder selections on follow-up commands such as `reassess`, keep saved history outside all input folders, and avoid symbolic links or overlapping directories.

## Keep references stable when checkouts move

Logical document paths are anchored to the folder `NAME` you pass on the command line rather than the raw filesystem path.

| What changed | Effect on baseline and lookup |
| --- | --- |
| Move a checkout to another directory, keeping the same `NAME` | **Unchanged** — logical paths and baseline digest stay identical. |
| Reorder `--dictionary` or `--kb` options | **Unchanged** — inputs are sorted before computing the baseline. |
| Edit unrelated Markdown prose outside requirement maps | **Unchanged** — unmapped prose stays out of the baseline. |
| Rename a folder `NAME` | **Changes baseline** — logical source paths change. |
| Two knowledge bases have files with the same filename | **Stay separate** — each knowledge base resolves map links inside its own folder. |
| Two dictionaries define the same term differently in the same language | **Stops with conflict** — resolve the conflict in the owning dictionary before rerunning. |

> **Note:** If two distinct terms share the same display label across loaded dictionaries, the CLI exits with status `2` and lists each matching identifier so you can pick the one you meant.

## Next steps

- Look up file formats, vocabulary fields, JSON schema, and exit codes in the [Workspace and output reference](reference.md).
- Compare proposed requirement changes and track saved scorecards in [Compare two verification rules](planning.md).
- Walk through the full Harbor Desk story in the [README](../README.md#did-jo-get-help-in-time) or check current limits in the [Scala capability inventory](port.md).
