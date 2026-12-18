# Design for comparing the Harbor Desk pilot

**Next product question.** Maya can already trace the difference between a
bot greeting and a human reply in the [Harbor Desk example](../README.md).
She now wants to compare changes to the service before approving a pilot.
This page proposes an experiment. It describes no new CLI option.

## Use the same conversation for each option

Jo reports a missing lamp. The Premium promise is a human reply within
five minutes of the first message. An automated greeting at eight seconds
cannot satisfy it. A person answering at seven minutes misses it by two.
A person who reviews and sends a draft still counts as the sender.

| Proposed change | What Maya needs to inspect |
| --- | --- |
| Drafts for staff | Who sent the first reply? Was a human already assigned? |
| Bot answers first | Does the dashboard hide a missed promise? What context reaches Sam? |
| Customer chooses | Can Jo ask for a person immediately without repeating the order number? |

Treat the observed times as fictional inputs for a single example. Do not
predict how fast a different service would respond without evidence.
Separate the customer's journey from the dependency paths that justify
each forecast.

## Handoff H1 · Scala planning maintainer

Start with the two existing comparisons, the [planning guide](planning.md)
and the [workspace reference](reference.md). Keep Account as a regression
fixture. First check whether the current planner can express these
alternatives without a new schema. Record the smallest missing relationship.

- Use one immutable baseline for all options. Preserve independent scenario
  IDs, assumptions and proposed edits. Evaluation must leave the baseline
  and the other alternatives unchanged.
- Trace the measures to their reports, the Premium promise and the review.
  Show a missing handoff observation as unknown. Preserve ambiguity when
  two sources use the same label for different concepts.
- Keep the responsible investigator, accountable decision maker and evidence
  producer distinct. A score, prior review or estimate cannot approve a pilot.
- Save only on request. Reopen the exact forecast, then compare a later
  observation against it. Preserve both revisions and explain changed
  dependencies, stale evidence and remaining gaps.

**Finish when** a product owner can explain the different outcomes using
the CLI and its JSON result offline. Include Cucumber examples for the bot
greeting, a human-sent draft and a missing transfer record. Run the existing
Account cases and Laika site checks. No chat integration, bot service,
identity provider, live observer or factory deployment is required.
