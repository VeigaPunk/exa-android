# Exa for Android (unofficial)

> [!IMPORTANT]
> ## [Download the APK: exa-android.apk](https://github.com/VeigaPunk/exa-android/raw/downloads/exa-android.apk)
>
> Always the latest version, with its [checksum](https://github.com/VeigaPunk/exa-android/tree/downloads). Needs Android 8.0 or newer. Open the downloaded file and
> allow "install unknown apps" for your browser or file manager when Android asks.
> Release notes: [all releases](https://github.com/VeigaPunk/exa-android/releases).

An Android app that works and looks like the Perplexity Android app, with
[Exa](https://exa.ai) as its only search and answer provider. You sign in with your
own Exa account or Exa API key; the app talks to Exa directly and has no server of
its own. Source favicons, article images and your account picture load directly from
the sites that host them.

<p>
  <img src="docs/screenshots/sign-in.png" alt="Sign-in screen" width="19%">
  <img src="docs/screenshots/home-dark.png" alt="Home, dark theme" width="19%">
  <img src="docs/screenshots/thread.png" alt="Answer thread with sources" width="19%">
  <img src="docs/screenshots/thread-related.png" alt="Answer actions and related questions" width="19%">
  <img src="docs/screenshots/discover-dark.png" alt="Discover feed, dark theme" width="19%">
</p>

This is an independent project. It is not affiliated with, endorsed by or supported
by Exa or Perplexity; their names are used only to say what the app connects to and
what it resembles.

Coming from 0.2.2 or older? Those APKs were signed with a debug key, so Android will
not install this one over them: uninstall the old app first. Threads are stored only
on the device and are removed with it; export the ones you want to keep.

- Package / applicationId: `com.exaapk.app`, app label **Exa (unofficial)**.
- Kotlin + Jetpack Compose (Material 3), single activity, Navigation Compose,
  manual DI through `AppContainer`. minSdk 26, targetSdk 36, compileSdk 36, JDK 21.

## Signing in

The sign-in screen offers two routes:

| Route | Button | Credential | Requests go to | Answer pipeline |
| --- | --- | --- | --- | --- |
| Exa account (OAuth) | "Continue with Google", "Continue with email" | OAuth access token (scope `mcp:tools`), authorization code + PKCE | `https://mcp.exa.ai/mcp` (MCP over streamable HTTP, `Authorization: Bearer`) | `web_search_exa` for early sources, `agent_run` for the written answer |
| API key | "Use an Exa API key" | Exa API key | `https://api.exa.ai` (`x-api-key`) | `POST /answer` streamed over SSE; `POST /search` for Discover |

Both OAuth buttons open Exa's authorization page (`auth.exa.ai`) in a Chrome
Custom Tab, where the user continues with Google or email (it also creates
accounts). A WebView is never used: Google blocks OAuth inside WebViews. The
redirect `com.exaapk.app:/oauth2redirect` is received by
`data/auth/OAuthRedirectActivity`. `RoutingBackend` sends each request to the API
or MCP backend according to the stored credential.

## Asking from other apps

Share text or a link to **Ask Exa**, or select text and pick **Ask Exa** from the selection
menu. The text lands in Home's ask field, below any draft, and is only sent when you send it.

## iPhone and iPad

`ios/` is the same app for iOS 16 and later, in Swift and SwiftUI: both sign-in routes, answers that
stream in with sources and follow-ups, Discover, Library with search, export, and the settings. It is
made from the iPhone version of [Search](https://github.com/VeigaPunk/search-ipa), with Exa as the
only provider, and it answers in the language of the question.

What differs: an app sideloaded with a free Apple ID cannot put itself in the share sheet. To send text
from another app, make a shortcut with the action **Ask Exa** and turn on **Show in Share Sheet**.

The [iOS workflow](.github/workflows/ios.yml) builds `exa.ipa` on a GitHub Mac, unsigned by any Apple
account, and uses the app in a simulated iPhone against `tools/fixture-server`. Install the IPA with
[SideStore](https://sidestore.io), [AltStore](https://altstore.io) or
[Sideloadly](https://sideloadly.io) and your own Apple ID; a free one has to renew it every 7 days.

```sh
cd ios
swift test --package-path ExaCore   # the core, on a Mac or on Linux
xcodegen generate                   # Exa.xcodeproj, on a Mac with Xcode 26
```

## Build and install

```sh
export ANDROID_HOME=$HOME/Android/Sdk      # platform android-36, build-tools 36.0.0
./gradlew :app:assembleDebug               # → app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease             # → app/build/outputs/apk/release/ (R8-shrunk)
./gradlew :app:testDebugUnitTest           # JVM unit tests
./gradlew :app:lintDebug                   # Android lint; errors fail the build
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`assembleRelease` signs the APK when `keystore.properties` exists in the project root
(git-ignored; keys `storeFile`, `storePassword`, `keyAlias`, `keyPassword`) and writes
`app-release.apk`. Without that file it writes `app-release-unsigned.apk`, which is
what F-Droid's build server needs.

`local.properties` is git-ignored; use the `ANDROID_HOME` environment variable.
`gradle.properties` keeps a build's memory use small (2.5 GB heap, in-process Kotlin
compiler, 2-minute daemon idle timeout).

Toolchain: Gradle 9.6.1 (wrapper), AGP 9.5.2 with built-in Kotlin, Kotlin 2.4.21.

### Releases

The current release-signed APK is `exa-android.apk` on the
[`downloads` branch](https://github.com/VeigaPunk/exa-android/tree/downloads), which is
what the link at the top of this file opens; replace it there with every release. Notes
are on the [releases page](https://github.com/VeigaPunk/exa-android/releases). To cut a
release:

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` (the MCP client
   version and the Settings version row both read them) and add
   `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
2. `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleFixture`,
   then walk the fixture APK on an emulator: it is the release build pointed at the
   fixture server, so it shows what R8 broke.
3. Check the signer: `$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`
   must show certificate SHA-256
   `4b716fd4f0432a33d1710ccfa93ccfd3e518f7cf9f98e183ea19aefa61f4f67e`
   (0.3.0 and 0.3.1: `7e2feefcd25c332ade85afea9e38e5e73fd8e99784ea77c2c1472e3634a61bd7`). An APK signed
   with any other key cannot update an installed copy.
4. Commit, tag and push, then copy the APK to `exa-android.apk` and run
   `gh release create v<versionName> exa-android.apk --target main`.

The signing key is not in this repository. Losing it means no further updates to
installed copies, so it is kept, with its password, in a backup outside the build host.

The release APK is built to be reproducible from its tag: check out the tag, run
`./gradlew :app:assembleRelease` without `keystore.properties`, and compare with
`apksigcopier compare exa-android.apk --unsigned app/build/outputs/apk/release/app-release-unsigned.apk`
(`apksigcopier` is on PyPI).

### Why some libraries are not the newest release

compileSdk is held at 36 on purpose (android-37 is not installed on the build host).
These newer releases declare `minCompileSdk=37` in their AAR metadata and fail
`checkDebugAarMetadata` against android-36, so the catalog pins the newest release
that still builds against 36:

| Library | Pinned | First release that needs compileSdk 37 |
| --- | --- | --- |
| Compose BOM | 2026.06.01 (Compose 1.11.4, Material 3 1.4.0) | 2026.08.00 (Compose 1.12.0) |
| navigation-compose | 2.9.8 | 2.10.0 |
| androidx.core | 1.18.0 | 1.19.x |
| lifecycle (compose) | 2.10.0 | 2.11.0 |
| OkHttp / mockwebserver3 | 5.4.0 | 5.5.0 |
| Coil 3 | 3.5.0 | 3.6.x |
| multiplatform-markdown-renderer | 0.41.0 | 0.42.0 |

Moving to the newest releases is one deliberate step: install `platforms;android-37.x`,
set `compileSdk = 37` in `app/build.gradle.kts` (targetSdk can stay 36), and bump
the versions above in `gradle/libs.versions.toml`.

## Fixture build

There is no Exa credential on the build host, so a separate `fixture` build type
exercises the real app against deterministic, spec-shaped Exa responses.
`./gradlew :app:assembleFixture` produces `app/build/outputs/apk/fixture/app-fixture.apk`:
the release build (same R8 shrinking, not debuggable) with the changes below, under
the same `applicationId`. It is signed with the debug key, so it installs over a debug
APK, but a release-signed install has to be uninstalled first.

What the variant changes:

- `app/src/fixture/java/com/exaapk/app/BuildHooks.kt` installs an OkHttp interceptor
  that rewrites requests by host, preserving method, headers, query and body:
  `api.exa.ai` → `http://10.0.2.2:8787/api`, `mcp.exa.ai` → `…/mcp-host`,
  `auth.exa.ai` → `…/auth`. `10.0.2.2` is the emulator's alias for the host machine.
  Every other host passes through untouched. The port is compiled in from the Gradle
  property `fixturePort` (default 8787).
- `app/src/fixture/AndroidManifest.xml` sets `android:usesCleartextTraffic="true"`
  (the fixture server is plain HTTP on the host loopback).

The `debug` and `release` builds do not contain the interceptor (`app/src/debug` and
`app/src/release` provide a no-op `BuildHooks.configure`), and the main manifest sets
`android:usesCleartextTraffic="false"`, which also covers Android 8.0 and 8.1, where
cleartext is otherwise allowed by default.

Start the fixture server on the host (Bun, no dependencies):

```sh
bun tools/fixture-server/server.ts              # binds 0.0.0.0:8787; public base http://10.0.2.2:8787
bun tools/fixture-server/server.ts --access-ttl 65   # short-lived tokens, to watch a refresh
```

`--port` defaults to 8787, `--public-base` to `http://10.0.2.2:8787` (the
absolute host used in browser and OAuth URLs), and `--access-ttl` to 3600
seconds.

To use another port, build the APK for it and start the server on it; the three
values have to agree:

```sh
./gradlew :app:assembleFixture -PfixturePort=8899
bun tools/fixture-server/server.ts --port 8899 --public-base http://10.0.2.2:8899
```

Every `/api` route requires the API key `fixture-key` (`x-api-key` or
`Authorization: Bearer`), so the "Use an Exa API key" sign-in accepts it. A wrong or
missing key returns `401 INVALID_API_KEY` on any method. The app's credit-free key
check is `GET /api/websets/v0/teams/me`, which returns a fixture team for
`fixture-key` and the usual 401 otherwise. `/api/answer` scenarios are selected by
text in the query:

| Query contains | Behaviour |
| --- | --- |
| `fixture:error` | a few deltas, then an in-stream `ERROR` chunk (500, "Upstream model failed") |
| `fixture:429` | HTTP 429 `RATE_LIMITED` |
| `fixture:402` | HTTP 402 `OUT_OF_CREDITS` |
| `fixture:slow` | 300 ms between deltas, for testing Stop |
| `fixture:short` | a one-sentence answer with 2 citations and no markers |
| `fixture:links` | a one-paragraph answer with an inline Markdown image and `file:`, `tel:` and `market:` links, which the app must neither load nor open |

`POST /answer` with `"stream": true` replays a long Markdown answer (headings, list,
table, fenced code, inline citations) as OpenAI-style delta chunks with 25–40 ms
gaps, then a citations chunk with 8 sources, then a cost chunk. Sending
`"model": "exa-research"` delays the first chunk by 4 s. Without `stream`, a request
with `outputSchema` returns `answer.questions`, and one without returns the full
answer string plus citations. `POST /search` returns 20 news-like results whose
content changes with the query topic. `GET` and unknown `/api` paths return the
`{"requestId","error","tag"}` envelope with 404.

### Exa account (OAuth + MCP)

The fixture also stands in for `auth.exa.ai` and `mcp.exa.ai`:

- `GET /auth/.well-known/oauth-authorization-server` returns metadata whose
  endpoints are absolute `<public-base>/auth/...` URLs. The app does not inspect
  `issuer` and accepts these non-https endpoints, so it needs no change.
- `POST /auth/api/oauth/register` returns a `client_id` like `mcp_fx…`. Any id
  with that prefix is accepted again after a server restart (the app caches its
  client id).
- `GET /auth/oauth/authorize` validates the client, redirect URI,
  `response_type=code`, `state` and an S256 `code_challenge`, then redirects to a
  small mobile-friendly **Exa Login (fixture)** page. Its "Continue with Google"
  link opens `com.exaapk.app:/oauth2redirect?code=…&state=…`; "Deny" returns
  `access_denied`. No real Google sign-in or Android account is involved.
- `POST /auth/api/oauth/token` validates the one-time code, redirect URI, client
  id and PKCE verifier (`S256`), and returns a JWT-shaped access token whose
  payload carries `Ada Fixture` / `ada@example.com`. `refresh_token` rotates the
  refresh token; reusing the old one fails with `invalid_grant`.
  `POST /auth/api/oauth/revoke` accepts any token. An unknown client gets a 200
  error page, which makes the app register a new client and retry.
- `POST /mcp-host/mcp` speaks MCP over SSE (`event: message` / `data:`). It
  requires `Authorization: Bearer <a current fixture access token>`; anything
  else is a 401 with `WWW-Authenticate`. It implements `initialize`,
  `notifications/initialized`, `tools/list` and `tools/call` for
  `web_search_exa`, `web_fetch_exa`, `web_search_advanced_exa` (only when
  requested with `?tools=…`) and `agent_run`.

`web_search_exa` returns 8 sources in the live text format. The advanced tool
with `category: "news"` returns 20 dated items for Discover. `agent_run` returns
`status: "running"` after about 2 s, then zero to two more running replies
depending on `effort`, then the completed package with a structured Markdown
`answer` (heading, list, table, code block and `[n]` citations), `sources` and
`relatedQuestions`. Its scenarios are separate from `/api/answer`:

| Run query contains | Behaviour |
| --- | --- |
| `fixture:error` | the run fails (`isError`, "Upstream model failed") |
| `fixture:slow` | keeps reporting running for 30 s, then completes |
| `fixture:plain` | completes with plain `output.text` and grounding only, no structured answer |

The server logs one line per request, including the JSON-RPC method or tool call.

## Verification status

0.3.1 (versionCode 6) was checked on emulators on 2026-11-27. "Fixture build" below is
`app-fixture.apk`: the R8-shrunk release build pointed at the fixture server.

- Android 16 (API 36), fixture build, routes: API-key sign-in (wrong and valid key);
  Exa-account sign-in through a Custom Tab with the PKCE code exchange, Deny, a closed
  tab, a rotation while the tab is open, and a forged redirect followed by the genuine
  one; streamed answers, follow-ups, Stop, in-stream errors with Retry, 429, 402 and
  every answer mode; answers through MCP `web_search_exa` + `agent_run`, with Stop
  sending `notifications/cancelled`; token refresh with 65-second tokens (reused for
  the first half of their life, one refresh after expiry, one refresh for two requests
  at once); `fixture:links`; Markdown and PDF export through the system file picker;
  Library, Discover, Settings and the licences sheet; three sign-out and sign-in cycles.
- Android 16, fixture build, rotation and process death: the API-key sheet, a Home
  draft with its mode and focus, a streaming and a finished thread, the sources and
  export sheets, the thread menu, Discover's topic and scroll position, Library's
  search, row menu and Undo, the Settings dialogs, and Back after a restore.
- Android 16, fixture build, layout: every screen in light and dark, at font scales
  1.0, 1.3 and 2.0, at 320dp width and in landscape; the accessibility tree of every
  screen for unlabelled controls and targets under 48dp, and Home, a thread and
  Discover again with TalkBack on. One limit remains: in landscape with the keyboard
  open at font scale 1.3 or more, the top edge of Home's ask bar has to be scrolled
  into view.
- Android 8.0 (API 26), fixture build, 320dp screen: both sign-in routes, streamed and
  MCP answers, Stop, Retry, `fixture:links`, both exports, Library, Discover, Settings,
  light and dark, rotation, process death, the navigation bar and keyboard insets; the
  stored credential file holds no plaintext key. The system image has no working
  browser, so the account route ran with Firefox installed; with no browser the app
  says so instead of crashing.
- Release-signed APK: installed over the published 0.3.0 on Android 16 and on
  Android 8.0. On both, "Continue with Google" registered a client with live
  `auth.exa.ai` and opened the real login page, closing it returned without an error,
  and live `api.exa.ai` rejected an invalid API key. An unsigned build of the tag
  reproduces the APK (the `apksigcopier` check under Releases).
- JVM: `./gradlew :app:testDebugUnitTest :app:lintDebug` passes locally and in CI.
  Keyless MCP search and Discover pass against live Exa
  (`EXA_LIVE=1 ./gradlew :app:testDebugUnitTest --tests '*McpLiveTest'`).

Not checked: physical devices, Android 9 to 15, tablets and foldables, and what
TalkBack actually speaks (only its tree was read).

Not yet run against live Exa, because it needs a real account or key: a completed
login and token exchange, `agent_run` (its request and result shapes come from the
open-source `exa-mcp-server` code), a streamed `/answer`, `/search`, and Exa's
native inline-citation format.

Cost per question on the Exa-account route follows Exa Agent's fixed efforts:
Fast `minimal`, Search `low`, Pro `medium`, Research `xhigh` (`Requests.effort` in
`data/exa/mcp`). Check <https://exa.ai/docs/agent/quickstart.md> for current prices.

Stopping an answer on the Exa-account route ends it in the app and sends the MCP
`notifications/cancelled` notice, but the published `exa-mcp-server` does not cancel
the Agent run for it, so a stopped Research run can keep using credits on Exa's side.

## Layout

```
app/src/main/java/com/exaapk/app/
  ExaApp.kt, MainActivity.kt, AppContainer.kt   app entry, manual DI
  core/Models.kt, core/Contracts.kt             shared models and interfaces
  ui/theme/                                     ExaTheme, ExaTheme.colors, JetBrains Mono typography
  ui/components/                                AskBar, Favicon, ExaWordmark, ErrorNotice, Skeleton
  ui/nav/                                       AppNavHost (auth gating, tabs, routes), LocalAppContainer
  data/exa/RoutingBackend.kt                    picks the API or MCP backend per request
  data/exa/api/                                 ApiExaBackend (api.exa.ai)
  data/exa/mcp/                                 McpExaBackend (mcp.exa.ai)
  data/auth/, data/settings/,
  ui/auth/, ui/settings/                        OAuth + API key sign-in, settings
  data/threads/, ui/thread/                     thread storage, answer engine, thread screen
  ui/home/, ui/discover/, ui/library/           Home, Discover, Library tabs
app/src/test/java/com/exaapk/app/               unit tests, same sub-paths as main
```

Navigation: `AuthState.Loading` shows the splash, `SignedOut` shows the sign-in
screen, `SignedIn` shows the bottom-bar shell (Home / Discover / Library) with
`thread/{id}` and `settings` pushed over it without the bottom bar.

## Design

Perplexity-like: near-black dark theme and off-white light theme, hairline borders,
large radii, one accent colour (Exa blue `#1F40ED`, lifted to `#91A4FF` in dark), and
a large query-as-title type scale. Screens read extra tokens from `ExaTheme.colors`
instead of hard-coding colours.

Typeface: [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono), using the
Nerd Fonts patched Mono face in four static weights (400/500/600/700). The bundled
TTFs retain Latin, Greek, Cyrillic, punctuation, arrows, maths, box-drawing and
currency glyphs. Licence: SIL Open Font License 1.1, shipped in
`app/src/main/assets/licenses/JetBrainsMono-OFL.txt`.

The launcher icon is an original single-stroke lowercase "e" on Exa blue; it does
not reuse Exa's or Perplexity's logo artwork.

## License

The app's source is under the [MIT License](LICENSE). The APK also contains
third-party libraries under the Apache License 2.0 (AndroidX and Jetpack Compose,
Kotlin and kotlinx, OkHttp, Okio, Coil, the Markdown renderer and others) and the
protobuf-lite runtime inside AndroidX DataStore under the BSD 3-Clause License, and
the JetBrains Mono font under the SIL Open Font License 1.1 (see Design above). Each
component, its licence and the full licence texts are listed in
[`THIRD_PARTY_NOTICES.txt`](app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt).
Exa's API and MCP server are used under Exa's own terms with the credential you sign
in with.
