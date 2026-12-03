# Testing

## Tested here (cloud container and CI)

| Area | Tests | What they prove |
|---|---|---|
| SUL parser, evaluator, builtins | `SulParserTest`, `EvaluatorTest` | Streaming line application, patches, `del`, fences, templates, lambdas, money and date helpers. |
| Runtime and sandbox | `RuntimeTest` | Actions, list item write-through, datasets, endless JS loops stopped in under 5 s, JS cannot see `fetch`/`require`, secrets never enter state, host allow-list. |
| Blueprints | `BlueprintTest`, `GoldenTest` | All 15 ready-made apps parse, lint clean, start headless and open for 0 tokens. |
| Router, prompts, agent loop | `AgentTest` | Intents, 6–12 contracts, cached kernel, edits send only the app and get only a patch, repairs send only errors and escalate, refusals and offline are friendly, proxy SSE client. |
| Memory and lessons | `MemoryTest` | Apps and ports, combine finds both apps with no model call, fuzzy recall, bi-temporal facts, capsule ≤800 tokens, datasets and live ports, event compaction, lesson safety rules, bandit promote/drop, cap, archive, reflection, nightly skills. |
| Session | `SessionTest` | Offline blueprints, new → edit → undo, learning from a quick correction, key and permission gating, failed edit restores the screen, keys never stored in memory. |
| Edge cases from the plan | `EdgeCasesTest` | Network drop mid-stream keeps what rendered; unknown components fixed without a model call; missing sensor and denied location don't crash; 10,000 rows stay fast and never reach the model; fetched text cannot add capabilities or code; undeclared hosts and plain http refused; kid mode; state survives process death; offline keeps saved apps working. |
| Game kit | `GameKitTest` | Real headless Chromium: a cat-catches-fish game runs 600+ frames with tilt and taps; a broken game shows its error; `while(true)` is stopped; network requests are blocked by the CSP. |
| Golden suite | `GoldenTest` | 50 tasks, every task routes to its intent; the checks catch bad apps; the pack gate rejects a pack that breaks blueprints. |
| Proxy | `proxy/test/proxy.test.js` (13) | Streaming, fallback only before text, no fallback for bad requests, key errors never leak, input validation, app tokens, daily cap and reset, OpenRouter SSE parsing. |
| UI | `desktop` screenshot tests | Every blueprint, the home grid (light and dark), an app, a half-streamed app, the key card, the learned screen render headless without errors. Images in `docs/screenshots`. |
| Android build | CI `android` job | The app compiles against Android SDK 35 and its resources (harness pack, blueprints, game kit) are on the classpath. |

Headless screenshots show emoji in monochrome because the test renderer has no colour emoji font. On a phone they are in colour.

## Needs a real phone

* Permission prompts, location fix and city name, sensors (tilt, compass, steps, light), camera capture, voice input, text to speech, haptics, notifications.
* The game WebView with real tilt, and performance on low-end devices.
* Keystore encryption of API keys.
* The live model path end to end (needs a deployed proxy with keys): run the live golden suite to measure pass rate and median tokens.
