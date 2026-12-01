# Senfo Bench

A scoreboard for the harness, run on every release. Design: the "How we prove it beats other harnesses"
section of the harness research doc.

| Part | What it measures | Status |
|---|---|---|
| Heal | Injected faults: recovery rate, data lost, tokens spent healing | Runs in CI on every push, no model needed. Latest: [heal.md](heal.md) |
| Build | Working-app rate, time to first screen, tokens per working app on the golden and held-out tasks | Needs a real model: run CI manually with `golden_proxy=<proxy url>` |
| Learn | Tokens and repairs per request, day 1 vs day 14 of a replayed usage script | Needs a real model; not run yet |
| Upgrade | Self-upgrade asks (voice, step counter widget, offline translator) that pass the gate and still work 7 days later | Needs a real model; not run yet |

Nothing in Build, Learn or Upgrade has been run against a real model yet, so there are no numbers for them.
