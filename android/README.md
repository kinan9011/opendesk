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

The same command is the `Android` job in CI (`.github/workflows/android.yml`, part of the
required `CI status` check) and the `android` area of `pnpm qa` (`qa/README.md`).

Where the home directory is read-only, `ROBOLECTRIC_REPO` names a writable directory for the
Android jar Robolectric downloads on its first run.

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
The Agent pages (Bots with the look editor, Behaviour, Knowledge, Procedures, Tools, Playground and Tests; `core/settings/agent`, `core/settings/botlook`, `core/stores/settings/agent`, `ui/settings`) are on the same engine; the bot look is drawn from a pure scene whose output matches the server's 64 fixtures. The Agent overview, agent-to-agent, mail accounts, mail categories and the sidebar editor are not in this release.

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

A `v*` tag builds a signed bundle and uploads it to the internal track, when these repository
secrets exist (otherwise the job passes and says which are missing):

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
