# opendesk for Android

Kotlin and Jetpack Compose app (`de.swovo.opendesk`, minSdk 28, target 36). It talks to the
same public API as the web app and the iPhone app; `contracts/native.md` is the contract
(client header, device platform, push, App Links, human check). This is the platform
foundation (the build, the brand theme, the adaptive shell) plus the core: the API client, sign-in
(password, two-factor, OAuth, passkeys), several accounts, realtime, push registration and the
stores the first screens stand on. The section screens arrive in later waves.

## Build

JDK 17 and the Android SDK (platform 36, build-tools 36.0.0). The Gradle wrapper is checked
in (Gradle 9.9.2); after the first run it works offline.

```sh
cd android
export ANDROID_HOME=~/Android/Sdk          # or local.properties: sdk.dir=…
./gradlew assembleDebug lint testDebugUnitTest
```

`Taskfile.yml` wraps the common commands (`task --list` in `android/`). The repo root Taskfile includes it, so from
anywhere in the repo they are `task android:<task>`: `task android:build:apk` (debug APK), `task android:build:aab`
(release `.aab`), `task android:release VERSION_CODE=7 VERSION_NAME=1.2.3` (signed APK and AAB plus the release checks),
`task android:keystore` (creates `release.jks` and the gitignored `signing.env` that signs local releases),
`task android:test TEST='*InboxStoreTest'`, `task android:run` (install and start on a device), `task android:logcat`.
The other areas (desktop, web, server, ios, ...) are in the root `Taskfile.yml`.

The same command is the `Android` job in CI (`.github/workflows/android.yml`, part of the
required `CI status` check) and the `android` area of `pnpm qa` (`qa/README.md`).

Robolectric keeps the Android jar it downloads on its first run in the Gradle home
(`~/.gradle/robolectric`); `ROBOLECTRIC_REPO` names another directory.

## Release

A `v*` tag builds the signed bundle and uploads it to Google Play (`.github/workflows/android.yml`):
a prerelease tag (`v1.2.0-rc.1`) goes to the `beta` track, a plain tag to `production`. The signed
APK is attached to the tag's GitHub release. The first production release of the app is made by
hand in Play Console. Without the upload secrets nothing is signed or sent.

## Sign-in, sessions and storage

- Every request is a native request: `OD-Client: android/<version>` and never an `Origin`. The access
  token lives in memory; the refresh token is sealed with an Android Keystore AES-GCM key (never
  exported) in a DataStore file, one record per account, with the record's name as associated data.
  A 401 refreshes once for every caller at a time and retries once; a refused refresh signs the account out.
- Up to five accounts, each its own session. Signing out ends the session on the server and wipes the
  account's token, record and push device.
- Servers are chosen at runtime (`opendesk.sh` or an address): https only, no user information, no
  private or loopback host (a debug build may use `localhost` and `10.0.2.2` over http).
- Provider sign-in runs in a browser tab with PKCE (S256) and a `state`, and returns on
  `opendesk://auth/callback`. Passkeys use Credential Manager and need the app associated with the
  server (Cloud). The human check is Turnstile (`ui/turnstile`).
- Realtime is the Phoenix gateway over a WebSocket; the realtime token rides in
  `Sec-WebSocket-Protocol`, never in the URL.

## Push (FCM)

The Firebase project belongs to the app build, not to an instance. Supply its four public client
values when building, as Gradle properties (`-PFCM_API_KEY=…`) or environment variables; nothing is
committed and there is no `google-services.json`:

| value | where it comes from in the Firebase console |
| --- | --- |
| `FCM_API_KEY` | Project settings, the Android app's API key |
| `FCM_APP_ID` | the app's `1:<number>:android:<id>` |
| `FCM_PROJECT_ID` | the project id |
| `FCM_SENDER_ID` | the project number (cloud messaging sender id) |

Without all four the app builds and runs, push is off, and the account screen says so. CI passes them
from the repository variables of the same names to the release bundle. The instance that sends must
use the same project (`FCM_SERVICE_ACCOUNT`), or a relay that does.

## Daily work (inbox, ticket, live chat, notifications)

- `core/stores`: `InboxStore` (folders, views, team inboxes, filters, sort, search, bulk changes), `TicketStore` (one open ticket),
  `TicketComposer` and `DraftStore` (unsent replies, sealed per account, ticket and kind, wiped with the account), `NewTicketStore`,
  `SearchStore`, `ChatAlertsStore`, `WorkspaceLookupStore`. Realtime events are applied to them; there is no polling.
- `ui/inbox`, `ui/ticket`, `ui/notifications`: the list and the ticket in one adaptive scaffold (a phone shows one at a time, a tablet
  both, and an expanded window puts the ticket's details beside the thread). The state survives rotation and folding.
- Hardware keyboard: the web's shortcuts (`ui/shortcuts`, kept equal to `web/src/lib/shortcuts.ts` by `ShortcutsParityTest`):
  `j`/`k`, `o`, `x`, `e`, `r`, `n`, `a`, `i`, `s`, `p`, `t`, `h`, `g i`/`g m`, `c`, `Ctrl+K`, `Ctrl+Enter`.
- Email in a ticket is shown in a sandboxed WebView (`ui/ticket/email`): JavaScript off, no file or content access, a Content
  Security Policy and a request gate that answers every sub-resource, remote images and CSS `url()` only after the reader asks (per
  message), links judged by `LinkPolicy`. Attachments are saved and shared, never opened by an app picked from their type (`core/files`).
- Push: an alert is data only; `PushNotifications` builds it from the app's own strings, with Reply, Assign to me and Mark read
  (`PushActions`, run for the account the push belongs to).

## Ollie, Collab mail, contacts and Spaces

- `core/stores`: `AssistantStore` (streamed runs, approvals, history, tips), `TicketAi` (summary, suggested reply, draft, rewrite, translate,
  ask, triage), `MailStore`, `MailThreadStore`, `MailComposeStore` (Collab mail, memory only), `DirectoryListStore`, `ContactDetailStore`,
  `CompanyDetailStore`, `DirectoryEdits` (contacts and companies), `SpacesStore`, `OverviewStore`, `EverywhereStore`, `FeaturesStore` (AI and Collab on
  or off, as the API says).
- `ui/assistant` (panel, approval card, safe markdown), `ui/mail`, `ui/directory`, `ui/spaces`; Mail and Contacts are list-detail like the inbox, Ollie
  is a side pane on an expanded window and a sheet below it (`Ctrl+J`). Mail has the web's mail keys.
- Mail renders only through the inbox's sandboxed message view; nothing of a mailbox is kept after sign-out.

## Knowledge base, wiki and reports

- `core/stores`: `KnowledgeHub` (one per account and workspace), `KbStore`, `ChangelogStore`, `KnowledgeRecordStore` (an article or an entry and
  its form), `WikiStore` and `WikiTree` (both trees, favorites, trash and Undo), `WikiPageStore`, `WikiSaver` (autosave), `WikiDatabaseStore`,
  `ReportsStore`; `core/support`: `KbMarkdown` (strict markdown, exact round trip), `WikiReadable`, `InAppLinks`, `WikiEmoji`.
- `ui/kb`, `ui/wiki`, `ui/reports`, `ui/richhtml`: lists beside the record on a tablet (`ListDetailHost`), the one sandboxed document view for every
  stored body, charts on a Compose Canvas. The web's page keys and `g` chords work with a hardware keyboard.
- A body is edited as markdown only when it converts and back without losing text (`b`/`i` become `strong`/`em`, `&nbsp;` and space runs one space, empty blocks and a link's `rel`/`target` are dropped); links are https, mailto, tel or app paths only; an update sends a body only when its text changed.
- Not on the phone: wiki pages with blocks are edited on the web (read-only here), canvas editing, page settings, import and export, publishing,
  analytics and the graph; reports have the preset periods only.

## Settings

Personal settings (Account, security, profile, appearance, this device, notifications, saved replies, views, keyboard shortcuts, about) and the workspace
pages General (with the starter Space), Members, Teams, Plan and billing (read only), Labels, Custom fields, SLA policies, Assignment, Triage, Business hours, Automations, AI, Integrations, Email design and Import (on the web), API keys, Webhooks, Audit log and AI clients, in a list beside the page
(`ui/settings`, `core/settings`, `core/stores/settings`; the menu lists only pages that are built and allowed). Secrets the server shows once go to a
full-screen overlay with the window flagged secure and are dropped when it closes, the account or workspace ends, or five minutes have passed since the app left (or since the secret arrived while it was away);
every sensitive change goes through `StepUp` (the API's own sign-in answers); controls follow the member rules and a `403 forbidden` removes them;
payments and what the app does not edit open the web on the instance's own origin (`contracts/native.md` "Settings on Android"). The Inbox settings run on one typed form engine
(`core/settings/spec`: a field has one type, an update carries only what changed). Escape closes a page's open record and the pages are in the command palette. The Channels pages (mailboxes, brands and widgets, routing, phone, support channels) are built on it;
server passwords and provider credentials are write-only boxes that are blanked as they are sent, and the widget secret and a phone webhook address show only on the secure overlay.
The Agent pages (Bots with the look editor, Behaviour, Knowledge, Procedures, Tools, Playground and Tests; `core/settings/agent`, `core/settings/botlook`, `core/stores/settings/agent`, `ui/settings`) are on the same engine; the bot look is drawn from a pure scene whose output matches the server's 64 fixtures. The Agent overview (the figures, the setup checklist and the replies that need a look), agent-to-agent (a member's own sharing), mail accounts (list, rename, sharing, sync now, disconnect; connecting stays on the web) and inbox categories (workspace and team sets), and a widget's topics, offsets and file types are built on the same engine (`core/settings/collab`, `core/stores/settings/channels`; `contracts/native.md` "Carried settings"). Support channel destinations (per connection: add from the provider's channel list, edit, remove; conditions stay on the web), a brand's three pictures and its custom help center address (bounded and re-encoded pictures, the server's own status words, DNS records to copy) and a new mailbox that receives by forwarding or IMAP and sends over SMTP or through opendesk (always signed in to the servers first, passwords write-only) are built on the same engine (`core/settings/channels`, `core/stores/settings/channels`, `core/images/ImageUpload.kt`; `contracts/native.md` "Channel destinations, brand pictures and mailbox create"). The sidebar editor is not in this release.

## What is here


- `ui/theme`: palette, type and theme. Colours are `brand/tokens.css` and the web theme
  (`web/src/styles/app.css`), kept identical by `TokensParityTest`; Geist and Geist Mono are
  the iPhone app's font files (SIL OFL, `assets/licenses`).
- `ui/shell`: the adaptive shell. The window width class chooses the navigation: a bottom bar
  under 600 dp, a rail from 600 dp, a permanent 240 dp drawer from 840 dp (`--pane-nav`).
  `NavLayoutTest` and `AppShellTest` cover the three.
- `ui/turnstile`: the human check, Turnstile in a WebView (`contracts/native.md` "Human check on
  Android").
- Manifest: no cleartext traffic, no backup of app data, every component's `exported` set, no
  orientation lock (the app resizes with the window), WebView debugging never enabled.

## Release and Google Play

A `v*` tag builds a signed bundle and uploads it, when these repository secrets exist (otherwise
the job passes and says which are missing). A plain version such as `v1.2.3` goes to the
**production** track; a prerelease such as `v1.2.3-beta.1` goes to the `beta` (open testing) track
(`.github/workflows/android.yml`). The first bundle is uploaded by hand to internal testing:

| secret | what |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | the upload keystore, base64 |
| `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | its passwords and key alias |
| `PLAY_SERVICE_ACCOUNT_JSON` | a Play Console service account key with release rights for the app |

The version code is the workflow run number and the version name the tag without its `v`.
Locally, a release is signed only when `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` are all set; otherwise `bundleRelease` is
unsigned. Google Play needs the app created in the Play Console and a first bundle uploaded by
hand before the API can publish to it.

For the Cloud, set the repository variables `ANDROID_APP_PACKAGE` (`de.swovo.opendesk`) and
`ANDROID_APP_FINGERPRINTS` (the SHA-256 fingerprints of the upload key and of Play's app
signing key) so the Pages build writes `/.well-known/assetlinks.json`; and
`FCM_SERVICE_ACCOUNT` on the API for push. Self-hosted instances set the same variables.
Nothing here has a default: the fingerprints belong to whoever signs the app.

## Demo mode

"No account? Try the demo" on the first-run sign-in opens a sample workspace on the phone (`demo/`, `ui/demo/`): an in-process backend behind the app's own client, nothing sent, nothing stored, gone on exit or restart (a folder a process death left is swept at the next start). It is a second container; the real one is never touched (`contracts/native.md` "Demo, accessibility and release on Android"). It covers the inbox, tickets, a new ticket, notifications, contacts, the knowledge base and changelog, the wiki, reports, and the settings an agent may read (own pages and the workspace's read-only pages); Spaces, Ollie and Collab mail are hidden in it. The member is an agent, so no admin control and no secret page is drawn. Every control of the ticket screen works over it (`DemoTicketControlsWalkTest` taps them all; delete, merge, side conversations, notes, bulk edits and the rest answer as the Go handlers do). One workspace has data; the second membership exists only for the sign-in picker. It ships in release builds, for Play review and for people without an account.

## Accessibility, dark mode and tablets

`Modifier.tap` (`ui/components/Tap.kt`) is the only way something is tapped: a role and 48 dp. `src/test/.../a11y` holds the semantics audit and `ScreensAuditTest` (the screens at 360, 600 and 840 dp, light and dark, and at font scale 2.0). `ui/theme` holds the palettes: the web's, with the listed Android-only differences for contrast, proven by `ContrastTest`. A chip that can be on or off says which (`Chip`; `ActionChip` is a plain button). TalkBack, text clipping at large fonts and pixel contrast were not run (no device).

## Release runbook (what the maintainer does)

Everything outside the repository is **BLOCKED_ENVIRONMENT** for the person who prepared this release: it needs accounts and secrets.

1. Play Console: create the app `de.swovo.opendesk`, fill the listing from `android/play/` (copy, data safety, content rating, privacy policy address, screenshots from the shot list; screenshots could not be taken without a device). Upload the first bundle by hand once: the API cannot create a release for an app that has none.
2. Upload key: create a keystore, keep it safe, enrol in Play App Signing. Set the repository secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
3. Play service account: create one with release rights for the app and set `PLAY_SERVICE_ACCOUNT_JSON`.
4. Push: create the Firebase project, set the repository variables `FCM_API_KEY`, `FCM_APP_ID`, `FCM_PROJECT_ID`, `FCM_SENDER_ID`, and give the sending server (or the relay) the same project's service account (`FCM_SERVICE_ACCOUNT`). Do not add `google-services.json`.
5. App Links: set `ANDROID_APP_PACKAGE` and `ANDROID_APP_FINGERPRINTS` (the upload key's and Play's signing key's SHA-256) so `/.well-known/assetlinks.json` is written.
6. Tag `vN.N.N`: CI builds the signed bundle with `-PversionCode=<run number> -PversionName=N.N.N` and uploads it to the production track (the beta track for a prerelease tag). Without the secrets the job passes and says which are missing. On every push CI builds the release unsigned and runs `android/scripts/check-release.sh`; for a tag the signed build (with the Firebase values) is built next to the bundle and inspected by the same script before the upload. CI is set there, so a check that cannot run fails.

To check a release by hand: `./gradlew assembleRelease bundleRelease -PversionCode=7 -PversionName=1.2.3 && scripts/check-release.sh 7 1.2.3`. It needs the SDK's `aapt2` and python3; a missing tool is reported "NOT RUN" (a failure when `CI` is set or `CHECK_RELEASE_STRICT=1`). It also reads the bundle's own manifest for the version and flags. The file checks are in `scripts/check_release.py`, which `CheckReleaseScriptTest` runs on made-up input.
