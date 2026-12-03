# Senfo Imagine

Ask for anything and get a live, working app in seconds: a weather card, a calculator, a month-spends dashboard with charts, a game where a cat catches fish, a lesson that teaches your kid the planets. Senfo remembers every app you make, reuses them, and can combine them ("put my spends and my to-do list on one dashboard").

Android first, iOS later.

<p>
<img src="docs/screenshots/shell-home.png" width="200">
<img src="docs/screenshots/shell-streaming.png" width="200">
<img src="docs/screenshots/app-spends.png" width="200">
<img src="docs/screenshots/app-weather.png" width="200">
</p>

## How it works, in one breath

The phone routes your request with zero tokens. Short asks ("weather", "calculator") open a ready-made app instantly for free. Everything else goes to Claude (Haiku 5.5 for quick edits and answers, Sonnet 5.5 for new apps, games and lessons), either straight from the phone with your own key or through an optional Senfo server, and streams back **SUL**, our compact line-based UI language. Each line renders the moment it arrives, a deterministic linter fixes common mistakes without another model call, and only real errors go back for a repair (at most twice, escalating the model). Logic runs in a QuickJS sandbox, games run in an offline WebView kit, and everything is saved in an on-device graph memory so the next request is a tiny patch instead of a new app.

Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Choices we made for you and how to change them: [docs/ASSUMPTIONS.md](docs/ASSUMPTIONS.md). What is tested where: [docs/TESTING.md](docs/TESTING.md).

## Repository

| Path | What |
|---|---|
| `core/` | Pure Kotlin (JVM): SUL parser and evaluator, 36-component catalog, linter, app runtime, QuickJS sandbox, router, harness pack, agent loop, graph memory, lessons, golden suite, session. No Android code, so it is fully tested on any JVM. |
| `ui/` | Shared Compose UI (renderer for all components, plus the shell: home, app screen, learned, settings). Compiled by both `app` and `desktop`. |
| `app/` | The Android app: SQLite, Keystore vault, sensors, location, camera, voice, notifications, game WebView. |
| `desktop/` | Headless Compose renderer used for screenshot tests (`docs/screenshots`). |
| `proxy/` | Node proxy that holds the Anthropic / OpenRouter keys, routes tiers to models, falls back, caps daily spend. |
| `tools/` | Playwright script that runs generated games in headless Chromium. |

## Run it

1. **App.** Open the repo in Android Studio (it finds the SDK and includes `:app`) and run, or `./gradlew :app:assembleDebug`. On first start, tap **Add a key** and paste an Anthropic or OpenRouter key (Settings → AI models). It is stored encrypted with the Android Keystore and generated apps can never read it. Ready-made apps work without any key.
2. **Server (optional).** For a hosted free allowance instead of user keys: `cd proxy && npm ci && ANTHROPIC_API_KEY=... OPENROUTER_API_KEY=... npm start` (or deploy with `proxy/render.yaml`), then paste its URL in Settings → Senfo server. See `proxy/.env.example`. To bake a URL into a debug build: `./gradlew :app:assembleDebug -Psenfo.proxyUrl=https://your-proxy`.
3. **Release.** CI builds a shrunk release APK and a Play bundle (`.aab`) on every push and starts the release APK on an emulator. Set `SENFO_KEYSTORE_B64`, `SENFO_KEYSTORE_PASSWORD`, `SENFO_KEY_ALIAS` and `SENFO_KEY_PASSWORD` as repository secrets to sign with your upload key; without them it falls back to the debug key.
3. **Tests.** `./gradlew :core:test :desktop:test` (JVM, no SDK needed) and `cd proxy && npm test`. CI runs all of it plus the Android build on every push and uploads the debug APK.

Live runs against real models (they cost a few cents, never run in CI):
- Golden suite, 50 tasks: `ANTHROPIC_API_KEY=... ./gradlew :core:test --rerun --tests '*GoldenTest.liveDirect*'` → [docs/bench/golden-live.md](docs/bench/golden-live.md)
- Human-style chats (casual, misspelled, mixed-language, changes of mind): `ANTHROPIC_API_KEY=... ./gradlew :core:test --rerun --tests '*HumanLiveTest*'` → [docs/bench/human-live.md](docs/bench/human-live.md)
- Through a server instead: `SENFO_PROXY_URL=https://your-proxy ./gradlew :core:test --tests '*GoldenTest.live*'`.

Privacy: [docs/PRIVACY.md](docs/PRIVACY.md) (draft for the store listing).
