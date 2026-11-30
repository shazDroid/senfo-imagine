# Architecture

```
 you ── prompt bar ──► Router (0 tokens) ──► blueprint? ──yes──► app opens instantly, 0 tokens
                          │ no
                          ▼
                   PromptBuilder: cached kernel + grammar │ 6–12 component contracts │ memory capsule ≤800 │ lessons ≤300
                          ▼
                   Proxy (keys, tier → model, fallback, daily cap)  ──SSE──►  SulParser (line by line)
                                                                              │ every line renders now
                                                                              ▼
                                                     Linter (auto-fix) → errors? → repair ×2, then a stronger model
                                                                              ▼
                                         AppRuntime (state, data, QuickJS logic, sensors, HTTP allow-list) + game WebView
                                                                              ▼
                                                     Memory (apps, ports, facts, events, traces) → lessons learn
```

## SUL, the Senfo UI Language

One statement per line, each keyed, so streaming is "apply each line" and an edit is "send only the changed lines".

```
app "Month Spends" icon="💸" color=#00B8A9
port out spends: Table = store("spends")
data thisMonth = filter(store("spends"), t => startsWith(t.date, slice(today(), 0, 7)))
data byCat = groupBy(thisMonth, "category", sum="amount")
state amount = null
fn add() = if(amount > 0, [save("spends", {date: today(), amount: amount}), set(amount, null), toast("Saved")])
root = Column(hero, Chart(byCat, type="donut", x="key", y="sum"), form, gap=14)
hero = Hero(money(sum(thisMonth, "amount"), "₹"), sub="Spent this month", icon="💸")
```

Statements: `app`, `need`, `state`, `data`, `port in|out`, `fn`, `id = Component(...)`, `root =`, `del`, `js … end`, `game … end`. Expressions have templates, lambdas, ~80 builtins (`core/.../sul/Builtins.kt`). The model never writes data, only bindings and queries, so 10,000 transactions cost zero tokens.

## The pieces

| Piece | File | Notes |
|---|---|---|
| Catalog | `core/.../catalog/Catalog.kt` | 36 components, each a one-line contract with "use", "never" and an example. Aliases (`TextField`→`Input`) and nearest-match for typos. |
| Linter | `core/.../lint/Linter.kt` | Fixes names and props, swaps the wrong control for the data (rich rows → Table, 2–3 options → Chips), adds a root, breaks cycles, infers capabilities, reports undefined names. Fixes are written back into the saved source. |
| Runtime | `core/.../runtime/AppRuntime.kt` | State, derived data, `get` (HTTPS, declared hosts only, 2 MB cap, keys filled natively), `store` datasets, sensors, location, ports, actions. |
| Logic sandbox | `QuickJsEngine.kt`, `Script.kt` | Fresh QuickJS per call, memory limit, loop instrumentation plus watchdog, no network or files; effects queued through `host.*` and checked by the kernel. |
| Game kit | `core/src/main/resources/gamekit/senfo-game.js`, `GameKit.kt` | Offline canvas engine (sprites, emoji, hits, tilt, tap, sound, timers). The page has a deny-all CSP and the WebView blocks network; the only exit is `SenfoHost.post`. |
| Router | `core/.../agent/Router.kt` | Intent (instant, new, edit, combine, game, lesson, question), tier, blueprint, contracts. All rules come from the harness pack. |
| Agent | `core/.../agent/Agent.kt` | Stream → parse → lint → repair loop → trace. Typed failures become friendly messages. |
| Proxy | `proxy/src` | Normalized SSE (`delta`, `fallback`, `done`, `error`), Anthropic first then OpenRouter (only before any text was sent), per-device daily cap, app tokens. |
| Session | `core/.../shell/Session.kt` | The whole app without Android: ask, stream into a draft, save, undo, key and permission gating, learning signals. |
| Shell UI | `ui/.../shell` | Pinterest-style home grid, streaming status pill, edit bar, key card with steps, "What Senfo learned", settings. |

## Self-improving harness

The kernel (Kotlin code) never edits itself. What can change is data:

* **Harness pack** (`resources/harness/pack.json`): prompts, router keywords, tiers, limits. Content-addressed by hash; `PackStore.install` validates size and content and runs a gate (the golden suite); rollback is a pointer flip.
* **Lessons** (`harness/Lessons.kt`): when you correct a fresh app within 3 minutes, or an answer needed repairs, the fast model writes one short lesson citing the trace id. Lessons enter a Thompson-sampling trial (promoted after 10 wins, dropped after 5 losses), are capped at 40 and 300 injected tokens, archived after 30 days unused, merged when near-duplicates, and can never mention permissions, hosts, keys or rule overrides. Untrusted sources wait for your OK. Every lesson shows on "What Senfo learned" with Undo.
* **Nightly** (`Nightly`, WorkManager while charging): compacts events older than 90 days, tidies lessons, promotes apps you kept 3+ times into skills.
* **Golden suite** (`eval/Golden.kt`): 50 tasks across every intent with executable checks (parses, lints, starts headless, has the right components and capabilities, first button changes state). The zero-token part runs in CI on every push and gates packs; the live part runs against a real proxy on demand.

## Memory

One SQLite file: `events` (zero-token log), `apps` / `ports` / `app_edges` (the app graph), `rows` (app datasets), `nodes` / `edges` (facts with valid-from / invalid-at, so a changed fact is invalidated rather than deleted), `skills`, `lessons`, `traces`, FTS4 index. Retrieval fuses full-text and a free hashing embedder by reciprocal rank, then walks one hop over related facts. The capsule sent to the model is capped at 800 tokens (profile card ≤150). Apps combine through typed ports: `port("spends")` reads the live rows of whichever app exposes `port out spends`, nothing is copied.
