# Assumptions

Shahbaz was asleep when these were needed, so we went with the research recommendations. Each one is easy to change.

| Assumption | What we built | How to change it |
|---|---|---|
| A small cloud proxy holds the API keys (keys inside an APK can be extracted) | `proxy/` (Node, official `@anthropic-ai/sdk`, OpenRouter over fetch) | Point Settings at any compatible server. Putting keys in the app would only need a new `ModelClient`; we don't recommend it. |
| Our own UI language (SUL) instead of plain A2UI JSON | `core/.../sul` | The internal model is A2UI-shaped (components, props, bindings), so an A2UI importer/exporter can be added later. |
| Memory stays on the phone for v1 | One SQLite file (`Memory`, `LessonBook`) | Encrypted cloud backup is a later phase. |
| Minimum Android 8.0 (API 26) | `app/build.gradle.kts` `minSdk = 26` | Change `minSdk`. |
| Model per tier and daily budget are configurable | Defaults: fast = `claude-haiku-5-5`, standard = `claude-sonnet-5-5`, power = `claude-opus-5-5`, effort `low`, 50 US cents per device per day | Env vars `MODEL_FAST`, `MODEL_STANDARD`, `MODEL_POWER`, `MODEL_EFFORT`, `DAILY_BUDGET_CENTS`, `PRICES_JSON` (cost estimate table). |
| "Anthropic API gateway" is unclear | `ANTHROPIC_BASE_URL` points the SDK at the direct API or any Anthropic-compatible gateway | Set the env var. `PROVIDER_ORDER=openrouter,anthropic` makes OpenRouter primary. |
| Long builds and test runs go to GitHub Actions | `.github/workflows/ci.yml` | Edit the workflow. |
| Server-side refusal fallbacks are off | `ANTHROPIC_FALLBACKS` unset | Set `ANTHROPIC_FALLBACKS=default` to enable (beta). |
| Router tiers: Haiku for edits and questions, Sonnet for new apps, games, lessons and combines, Opus after a failed repair or for very long asks | `core/src/main/resources/harness/pack.json` | Edit the pack (it is data; the learning loop may tune it too, gated by the golden suite). |
| Offline: saved and ready-made apps work, new apps show a friendly "you're offline" message | `Session` | A queue that retries when back online is a small follow-up. |
