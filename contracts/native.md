# Native apps (desktop, iPhone and Android)

Three native clients sit on the same public API as the web app (`contracts/api.md`):

| app | path | what it is |
| --- | --- | --- |
| Desktop | `desktop/` | Electron shell (macOS, Windows, Linux) that loads the instance's own web app in a window and adds what a browser cannot: OS notifications, a dock/taskbar badge, `opendesk://` deep links, auto-update, a translucent sidebar |
| iPhone | `ios/` | Native SwiftUI app (`de.swovo.opendesk`, iOS 26+) for daily work: inbox with folders, views, team inboxes, filters, bulk edits and search; new tickets; the ticket view (reply, note, side conversations, saved replies, attachments, details and custom fields, merge); live chat; notifications; Ollie (ticket AI and the assistant with approvals); Collab mail; contacts and companies; knowledge base and changelog; the internal wiki (its sections, favorites, private and team pages, the trash with Undo, verified pages, following, comment threads, database rows as a list, the web's blocks read as links and cards, and pages holding them edited as HTML; database views, values and inline comments stay on the web); reports; Spaces and the Everywhere lists; several signed-in accounts; personal settings (profile, security, notification preferences, saved replies, views, agent-to-agent) and every workspace settings page, grouped as on the web and read-only below admin. Email design, Import, provider sign-ins for mailboxes, Collab accounts and MCP tools, rich signatures and image uploads open the web app in an in-app browser that keeps its own web session |
| Android | `android/` | Kotlin and Jetpack Compose app (`de.swovo.opendesk`, Android 9+, minSdk 28, target 36) with the iPhone app's features, ported in waves. Phones, tablets and foldables: the shell adapts to the window width (below). It follows the iPhone app's behaviour on this API; the sections below say where Android differs (human check, push, App Links) |

Both work against opendesk Cloud and any self-hosted instance. The instance is chosen at
runtime, never at build time.

A `v*` release builds and publishes the server and desktop apps together, and the
same tag uploads the iOS build to TestFlight beside it, without holding the release
back. iOS Debug and Release simulator builds are part of required CI; iOS release
builds use production push and App Attest entitlements. Signing and upload are in
`ios/README.md`.

The Android build (debug build, lint and unit tests) is part of required CI. A `v*` tag also
uploads the signed Android bundle to the Google Play internal track beside the release, without
holding it back, and only when the upload secrets exist: without them that job passes and says
so. Signing and upload are in `android/README.md`.

## Finding an instance

The user types an address (`opendesk.sh` means Cloud). The client normalizes it to an
origin (adds `https://`; `http://` only for localhost and private addresses in debug
builds) and reads the runtime config the web app already uses:

`GET <app origin>/config.json` → `RuntimeConfig`

```jsonc
{ "apiUrl": "https://api.opendesk.sh", "gatewayUrl": "wss://gateway.opendesk.sh/socket",
  "selfHosted": false, "turnstileSiteKey": "…"?, "mailboxOAuth": ["microsoft"]?, "mailboxImap": false?,
  "helpDomain": "opendeskhelp.com"? }
```

`helpDomain` is `HELP_DOMAIN` (`HELP_DOMAIN` on Pages too): help centers are at
`https://<slug>.<helpDomain>`, else at `/help/<slug>` on the app's host. Clients link a brand's
help center by its `help_center.url` (contracts/teams.md "Help center addresses").

`mailboxOAuth` lists the providers (`google`, `microsoft`) whose sign-in the add-mailbox
flow offers. The self-hosted binary always writes it (from `GOOGLE_MAILBOX_OAUTH` and
`MICROSOFT_MAILBOX_OAUTH`); on Pages it is written only when `MAILBOX_OAUTH` is set. When it is
absent, a client follows `GET /v1/mailboxes/connect-options` alone; when present, a client
offers a provider's sign-in only if both agree. User sign-in is not affected.

`mailboxImap` is `MAILBOX_IMAP` (`MAILBOX_IMAP` on Pages too): whether mailboxes may receive over
IMAP. When false, the add-mailbox flow receives by forwarding only and connects Google and
Microsoft to send replies (`receive: "forwarding"`), and a mailbox that still receives over IMAP
shows `receiving: "imap_off"` (contracts/api.md "Email"). The self-hosted binary always writes it;
on Pages it is written only when `MAILBOX_IMAP` is set, and when it is absent a client follows
`mailbox_imap` from `GET /v1/mailboxes/connect-options`.

It is the JSON twin of `/config.js` (same keys, same values): the self-hosted binary serves
both (`internal/webui`), and on Cloudflare Pages `write-config.mjs` writes both. Cloud's app
origin is `https://app.opendesk.sh`. Then `GET {apiUrl}/v1/auth/config` tells the client
how to sign in (below).

## Sign-in

### Auth config

`GET /v1/auth/config` gains a `native` member:

```ts
type AuthConfig = { /* existing members */
  native: {
    app_attest: boolean;                  // App Attest proofs are accepted in place of Turnstile
    apple: boolean;                       // Sign in with Apple in the iPhone app (APPLE_BUNDLE_IDS)
    push: "direct" | "relay" | "off";     // how this instance reaches iPhones (see Push)
    android_push: "direct" | "relay" | "off"; // how this instance reaches Android phones (see Push (Android))
    relay_url: string | null;             // the relay origin when push or android_push = "relay"
  };
};
```

### Native sessions (refresh token in the body)

Browsers, the desktop app included, keep the refresh token in a cookie (one per signed-in
account, `od_rt_<user id hex>`, `contracts/tokens.md`) and never see it. The desktop app loads
the web app, so it can hold several accounts at once like any browser. The iPhone app has no cookie jar it trusts, so it receives the refresh token
in the response body and keeps it in the Keychain.

- A request is a **native request** when it carries `OD-Client: ios/<version>` or
  `OD-Client: android/<version>` **and no `Origin` header**. The app name is the whole prefix up
  to the slash: `android`, `androidx/1` and `Android/1` are not native clients. Browsers always send `Origin` on `POST`, so script in a page can never
  read a refresh token from a body.
- Every endpoint that issues a session (`/v1/auth/register`, `/login`, `/mfa`,
  `/oauth/exchange`, `/passkey/login/finish`, `/v1/auth/refresh`) answers a native request
  with `refresh_token` in the body (`CoreAuthResult.refresh_token`) and **sets no cookie**.
  Everything else about the session is unchanged: stored hashed, rotates on use, 30-day cap.
- A refresh answer can be lost (the app suspended or quit mid-request, a dropped connection), so
  the session remembers the access token each rotation issued until a request uses it. The
  previous refresh token presented again while that access token is unused rotates the session
  again from it; once it was used, the replay is a stolen copy and ends the session. Native
  requests get no `409 refresh_in_progress` grace: one client holds the token. The iPhone app keeps the
  refresh token in memory, writes it to the Keychain (again before the next request if a write
  fails), asks iOS for background time while a refresh is in flight, and treats a Keychain still
  closed after a restart as "unlock to continue", never as signed out.
- `POST /v1/auth/refresh` and `POST /v1/auth/logout` accept `{ "refresh_token": "…" }` in the
  body when there is no cookie.
- Sessions record their client (`sessions.client`: `web`, `desktop`, `ios`, `android`), taken from
  `OD-Client` (`desktop/<version>` is sent by the desktop shell's user agent suffix
  `opendesk-desktop/<version>`). `GET /v1/me/sessions` items gain `client`.
- **Several accounts on the iPhone.** The app holds up to 5 accounts at once, on one server or
  several, each its own native session: its refresh token in a Keychain item of its own
  (server + user id) and one client that rotates it. The list and the open account sit in the
  Keychain too. Switching account stops realtime and every store and starts them for the
  other account, as the web does. Signing in again to an account already held ends its
  earlier session (`/v1/auth/logout`); signing out of one account ends only its session. A
  version that held one account (its token under the server alone) moves it to its own item
  on the first launch after the update, so nobody is signed out by it.

- **Several accounts on Android.** The same up to 5 accounts, each its own native session. Each refresh
  token is sealed with an Android Keystore AES-256-GCM key (generated in the Keystore, never exported,
  usable while the phone is locked so a push can refresh) and kept in a DataStore file, one record
  per account named by server and user id, which is also the associated data, so a record cannot be
  moved to another account; the list of accounts, with names and addresses, is sealed the same way. The
  access token is never stored. A request that answers 401 refreshes once for every caller at a time
  and is retried once; a refused refresh, or a second 401, signs that account out of the phone. Signing
  out removes the phone's push device, ends the session (`/v1/auth/logout`) and wipes the record. A
  server address is https only, without user information, and not a private, loopback or link-local host
  (a debug build may use plain http to `localhost` and `10.0.2.2`).

### App Attest (iPhone stand-in for Turnstile)

Login, registration and password reset stay behind a human check. The web uses Turnstile;
the iPhone app proves it is the genuine app on a genuine device with App Attest. A native
request may send `app_attest` instead of `turnstile_token`; when Turnstile is off on the
instance, neither is needed.

| method | path | body → response |
| --- | --- | --- |
| POST | `/v1/auth/app-attest/challenge` | `{}` → `{challenge}`. 32 random bytes, base64url, single use, 5 minutes. Rate limited per IP |
| POST | `/v1/auth/app-attest/keys` | `{key_id, attestation, challenge}` → 204. Verifies the attestation (below) and stores the key. `400 invalid_attestation` |

A protected request carries:

```jsonc
"app_attest": { "key_id": "<base64>", "assertion": "<base64 CBOR>", "challenge": "<from /challenge>" }
```

The client asserts over `clientData = "opendesk-app-attest/v1\n" + action + "\n" + challenge`
(UTF-8), `action` one of `login`, `register`, `password_forgot`, `password_reset`. A failed
proof is the same `400 captcha_failed` as a failed Turnstile token. Password reset has no
Turnstile on the web (the emailed token is its gate), so its proof is verified when sent and
not required.

Verification (`internal/appattest`, Apple's App Attest server rules):
- Attestation: CBOR `fmt = "apple-appattest"`; `x5c` chains to the Apple App Attestation
  Root CA (embedded); nonce extension (OID `1.2.840.113635.100.8.2`) equals
  `SHA256(authData || SHA256(challenge))`; `key_id == SHA256(credential public key)`;
  `rpIdHash == SHA256(app id)` for an app id in `APP_ATTEST_APP_IDS`; counter 0; AAGUID
  `appattest` + 7 zero bytes (production), or `appattestdevelop` only with
  `APP_ATTEST_DEVELOPMENT=true`. The launch validation category (`apple_validation_category_01`,
  iOS 27 and later; a CBOR integer, or a byte string holding a little-endian integer) must be a
  distribution signing: TestFlight (2), App Store (4), ad hoc or enterprise (5), Developer ID (6)
  or another identity (10). A development build (3) passes only with `APP_ATTEST_DEVELOPMENT=true`;
  invalid (0) and system categories (1, 7 to 9) never. Assertions check it the same way.
- Assertion: ECDSA P-256 signature over `SHA256(authData || SHA256(clientData))` with the
  stored key; `rpIdHash` matches the key's app id; counter strictly greater than the stored
  one (then stored). The challenge is consumed on first use, success or not.
- Each key has a budget of protected requests per hour, on top of the per-IP and
  per-account limits that already apply.

`app_attest_keys`: `key_id` (pk), `app_id`, `public_key`, `counter`, `environment`,
`created_at`, `last_used_at`. Keys unused for 180 days are deleted by a periodic job.

### Human check on Android

Login, registration and password reset stay behind a human check, and the Android app uses
Turnstile, the check the web uses, so it works on every instance, self-hosted ones included. The
app renders the instance's Turnstile widget (`turnstileSiteKey` from `config.json`) in a WebView
whose page is loaded with the app origin (`https://<app host>/`) as its base URL, so the hostname
Turnstile reports is the app's own and the server's hostname check (`internal/captcha`) passes. The
token goes in `turnstile_token` as on the web. The WebView:

- has one message listener, limited to the app origin's main frame, and no JavaScript interface
  object; the widget posts its token (or a failure) to it;
- has no file or content access, refuses mixed content, never opens another window and refuses every
  top-level navigation away from its page.

A native Android request sends no `app_attest`. Play Integrity, the App Attest twin, is not used: it
needs Google-side keys self-hosted instances do not have.

### OAuth sign-in from a native client

Google and other providers refuse embedded browsers, so native clients run OAuth in the
system browser (desktop) or `ASWebAuthenticationSession` (iPhone) and get the result back
through the `opendesk://` scheme, protected with PKCE:

1. The client makes `verifier` (43..128 chars) and `challenge = BASE64URL(SHA256(verifier))`
   and opens
   `{apiUrl}/v1/auth/oauth/{provider}/start?client=native&code_challenge=<challenge>&state=<state>&redirect_to=<path>?`.
   `state` is optional, 16 to 128 characters of `A-Z a-z 0-9 - _` (anything else is
   `?error=invalid_request`); the Android app always sends one, from `SecureRandom`.
2. The callback, for a flow started with `client=native`, redirects to
   `opendesk://auth/callback?code=<one-time code>` (or `?error=<code>`) instead of the app, and
   with the `state` the client sent, unchanged and only on a verified callback (`&state=<state>`).
   The client accepts a callback only while its own sign-in is pending and only when `state`
   equals its own. A browser's flow ignores `state` and is unchanged. No other scheme or
   redirect target is accepted.
3. The client calls `POST /v1/auth/oauth/exchange` with `{code, code_verifier}`. A code issued
   to a native flow requires the verifier (`400 invalid_code` otherwise, and the code is spent).
   The desktop shell hands `{code, verifier}` to the page, which calls exchange itself so the
   cookie lands in its session; the iPhone app calls it as a native request.

`link_required` answers work as on the web: the client asks for the account password and
calls `/v1/auth/oauth/link`.

Mailbox and integration connections (Gmail, Outlook, MCP tools) are settings work: the
desktop app opens them in the default browser at the same app URL, and the result reaches
the desktop app through realtime events. The iPhone app opens the web app's page for them in
an in-app browser and reloads the setting when it closes; everything else about a mailbox or
integration (server settings, tools, tests, disconnect) is native.

### Sign in with Apple

The iPhone app signs in with Apple natively (App Store guideline 4.8), never through the web flow:
it leaves `apple` out of `providers` and shows Apple's own button (`SignInWithAppleButton`, black
in light mode and white in dark, the same size as the other providers and first among them) when
`native.apple` is true and email sign-in would pass the human check (no Turnstile, or App Attest
on). The same button is on the sign-up screen.

1. The app makes a random `nonce` (32 bytes, base64url) and asks for `fullName` and `email` with
   `request.nonce = hex(SHA256("opendesk-apple/v1\n" + apiUrl + "\n" + nonce))`, `apiUrl` being
   the instance's `apiUrl` without a trailing slash. The token is then good for that server only:
   another server the person signs in to cannot replay it here.
2. `POST /v1/auth/apple/native` with `{identity_token, authorization_code, nonce, name?, app_attest?}`
   (contracts/api.md), as a native request; `name` is `fullName` formatted, sent when Apple gave one.
   `app_attest` is the `login` proof email sign-in uses.
3. The answer is the exchange answer: tokens, `mfa_required`, or `link_required` (the app asks for
   the account password and calls `/v1/auth/oauth/link`).

Cancelling Apple's sheet is quiet. Both entitlements files carry
`com.apple.developer.applesignin = [Default]`. Account › Security lists the account's linked
sign-ins (`GET /v1/me/identities`), Apple among them, and unlinks one like a passkey.

### Passkeys

The WebAuthn RP ID is the app host. The iPhone app offers passkeys only where the app is
associated with that host: Cloud (`webcredentials:app.opendesk.sh`, served in
`/.well-known/apple-app-site-association` on the app origin). Self-hosted instances sign in
with password, OAuth or SSO in the app.

On Android the same association is Digital Asset Links: `GET /.well-known/assetlinks.json` on the
app origin (Cloud: `app.opendesk.sh`, written by the Pages build; a self-hosted instance serves it
itself) answers `application/json` with one statement for the `android_app` target, relations
`delegate_permission/common.handle_all_urls` (App Links for ticket links) and
`delegate_permission/common.get_login_creds` (passkeys). The package name and the SHA-256
signing-certificate fingerprints come only from configuration (`ANDROID_APP_PACKAGE`,
`ANDROID_APP_FINGERPRINTS`, both or neither, validated at boot, no defaults): without them the file
is not served. Self-hosted instances sign in with password, OAuth or SSO in the app, as on iPhone.

Credential Manager signs a native app's passkey ceremonies with the client data origin
`android:apk-key-hash:<base64url, unpadded, of the SHA-256 of the app's signing certificate>`, not the web
origin. The relying party therefore accepts that origin for each certificate in
`ANDROID_APP_FINGERPRINTS` (the upload key and Play's app signing key) beside the app origin, and none
when the variable is unset; every other origin stays refused. The RP ID is still the app host.

App Links: the manifest verifies `app.opendesk.sh` only. A self-hosted instance's https links are
matched by the app against the instance it knows, but the platform cannot verify a host that is chosen at
runtime, so they open in the browser unless the person sets the app as the handler.

## Push (iPhone)

### Devices

| method | path | body → response |
| --- | --- | --- |
| POST | `/v1/me/devices` | `{platform: "ios" \| "android", token?: string /* APNs token in hex (ios) or FCM registration token (android) */, relay_token?: string, environment: "production" \| "sandbox", app_version, name}` → `Device`. Exactly one of `token` (the platform's push is direct) or `relay_token` (relay). Upserts by token; binds the device to the calling session. An Android device always stores `production` |
| GET | `/v1/me/devices` | → `Device[]` for the user |
| PATCH | `/v1/me/devices/{id}` | `{muted_types?: NotificationType[]}` → `Device` |
| DELETE | `/v1/me/devices/{id}` | → 204 |

```ts
type Device = { id: string; platform: "ios" | "android"; name: string; app_version: string; environment: "production" | "sandbox";
  muted_types: string[]; current: boolean /* bound to the caller's session */; created_at: string; last_push_at: string | null };
```

`push_devices` stores the token hashed for lookup and sealed with `d.Box` for sending. A
device belongs to one session (a session keeps one device: a new token replaces the old):
logout, password change (other sessions), password reset, session revocation, refresh token
reuse and account deletion end the session and delete its devices in the same transaction,
so a signed-out phone stops receiving pushes at once. Sessions are account-wide, so removing
a member does not end them; it deletes the member's notifications in that workspace, and a
push is sent only while the recipient is a member, so that workspace's pushes stop at once.
APNs `410 Unregistered` / `BadDeviceToken` / `DeviceTokenNotForTopic` deletes the device.

A server keeps one device per token (`token_hash` is unique), so a phone with several accounts
gets one server's pushes for one of its accounts there: the one that registered last, which the
app does whenever an account opens. Accounts on other servers keep their own devices, and the
app registers a changed APNs token for them too. A push carries no user id, so the app reads
`server` and `workspace_id` to find the account it is for; tapping one for an account that
isn't open opens that account first, and its actions (reply, assign, mark read) run as that
account.
### Sending

`hd.Notify` (the single place notifications are created) enqueues `jobs.PushNotificationArgs`
in its transaction. The `core` worker loads the notification, sends nothing when the user's
`push` channel for its type is off in that workspace or notifications are paused
(`contracts/api.md` "Notification preferences and emails"), skips devices that muted its type
(a device's `muted_types` mutes that phone only, on top of the channel), computes the badge
(unread notifications across the user's workspaces) and sends one alert per device:

```jsonc
{ "aps": { "alert": { "title-loc-key": "push.<type>.title", "loc-key": "push.<type>.body", "loc-args": ["1234"] },
           "badge": 3, "sound": "default", "thread-id": "<ticket_id>", "category": "TICKET" },
  "od": { "v": 1, "server": "<API_URL>", "workspace_id": "…", "notification_id": "…",
          "ticket_id": "…"?, "ticket_number": 1234?, "type": "customer_replied" } }
```

Text comes from the app's localized strings (`loc-key`), in `ios/Opendesk/Resources/Localizable.xcstrings`:
a title and a body for every notification type (`internal/push` tests that each type of the
catalogue has both). The body may show the ticket number (`%@`, the only `loc-args`); the title
gets no arguments. With `push = "direct"` the alert
also carries `subtitle` = the ticket subject. A notification without a ticket (billing, AI)
has no `loc-args`, no `category`, and `thread-id` = its type. `apns-collapse-id` = notification id,
`apns-push-type: alert`, priority 10 (5 for badge updates). `POST /v1/notifications/read`
enqueues a badge update (`aps.badge` only) to the user's devices.

APNs: token auth (ES256 provider JWT from `APNS_KEY`, `APNS_KEY_ID`, `APNS_TEAM_ID`, renewed
every 50 minutes), HTTP/2 to `api.push.apple.com` or `api.sandbox.push.apple.com` by the
device's environment, topic `APNS_TOPIC` (default `de.swovo.opendesk`).

### Modes

- **direct**: the instance has an APNs key (Cloud). It sends itself.
- **relay**: no APNs key, `PUSH_RELAY_URL` set (self-hosted opt-in, e.g.
  `https://api.opendesk.sh`). Pushes go through the opendesk relay, which holds the key for
  the App Store app.
- **off**: neither. The app works without push and says so in its notification settings.

### Relay

Served by an instance with an APNs key or an FCM account and `PUSH_RELAY_SERVE=true` (Cloud). The relay sees
which instance pushes and the notification type and number, never ticket text, names or
email addresses.

| method | path | body → response |
| --- | --- | --- |
| POST | `/v1/push/relay/register` | `{platform?: "ios" \| "android", token, environment, instance: "<instance API origin>"}` → `{relay_token}`. Called by the app. `relay_token` is `d.Box`-sealed `{token, environment, instance}`; only the relay can open it. Rate limited per IP |
| POST | `/v1/push/relay/send` | `{relay_token, push: {kind: "alert" \| "badge", type?, notification_id?, ticket_id?, ticket_number?, workspace_id?, badge}}` → 204, `410 gone` when APNs drops the token. Signed (below). Rate limited per instance |
| GET | `/v1/push/instance-key` | on every instance: `{public_key}` (Ed25519, base64url) |

`send` requests carry `OD-Push-Instance: <API_URL>`, `OD-Push-Timestamp: <unix seconds>` and
`OD-Push-Signature: <base64url Ed25519 over timestamp + "\n" + body>`. The relay:
1. opens `relay_token` and requires its `instance` to equal `OD-Push-Instance`;
2. fetches `GET <instance>/v1/push/instance-key` (HTTPS, public addresses only, cached one
   hour) and verifies the signature, refusing timestamps more than 5 minutes off;
3. builds the APNs payload itself from the whitelisted fields (no subtitle) and sends it.

So a leaked relay token is useless to anyone but the instance that registered it. The
instance key is derived from `AUTH_SECRET` (HKDF-SHA256, info `opendesk-push-instance/v1`)
and needs no storage.

## Push (Android)

Android phones use the same `/v1/me/devices`, the same session binding and deletion rules, the same
`hd.Notify` job and worker, and the same per-type and per-device mutes as iPhones. What differs:

- **Mode per platform.** `native.android_push` is `direct` when the instance has an FCM service
  account (`FCM_SERVICE_ACCOUNT`, the Firebase key as JSON or base64 of it), `relay` when it has
  `PUSH_RELAY_URL` and no account, else `off`. An instance may push to iPhones directly and to
  Android through the relay, or the reverse. `POST /v1/me/devices` answers `422 push_unavailable` for
  the mode a platform does not have.
- **Provider.** Firebase Cloud Messaging HTTP v1 (`POST /v1/projects/<project>/messages:send`, OAuth
  access token from the service account, scope `firebase.messaging`, token endpoint
  `oauth2.googleapis.com` only). `404`, `UNREGISTERED` and `403 SENDER_ID_MISMATCH` delete the
  device. Errors name the HTTP status and FCM's error code, never a token or a message.
- **Payload.** An alert carries identifiers, the type, the ticket number and the badge, and never
  ticket text, a subject, a name or an address, direct or relayed:

```jsonc
{ "message": { "token": "<registration token>",
    "android": { "priority": "HIGH", "ttl": "86400s", "collapse_key": "<notification id>" },
    "data": { "v": "1", "kind": "alert", "server": "<API_URL>", "type": "customer_replied", "badge": "3",
              "workspace_id": "…", "notification_id": "…", "ticket_id": "…", "ticket_number": "1234" } } }
```

  An alert is **data only**: it has no `notification` block, so Firebase never shows it by itself and the app builds
  the notification in every app state, from its own strings, with the actions Reply, Assign to me and Mark read. The
  server sends identifiers only; the text is the app's (`push_<type>_title` and `push_<type>_body`), never a customer's.
  The actions run for the account the push names (`server` and `workspace_id`), and a reply typed into the notification
  goes out as escaped text with an `Idempotency-Key`. `ticket_number` and `ticket_id` exist only for a notification
  with a ticket. `thread_id` exists only for a Collab alert (`collab_assigned`, `collab_mention`) and names its
  conversation: a tap opens `/mail/assigned/<thread_id>` or `/mail/all/<thread_id>`; without it the tap opens the notifications list. The APNs
  `od` object carries the same `thread_id`. A badge update (reading notifications) is data only: `{"v":"1","kind":"badge","badge":"0"}`, priority `NORMAL`,
  `collapse_key` `badge`. As on iPhone, the app reads `server` and `workspace_id` to find the account
  a push is for.
- **Sender.** A registration token is valid only for the Firebase project of the app build that asked
  for it, so the project belongs to the app, not to an instance: the build is given its four public
  client values (`FCM_API_KEY`, `FCM_APP_ID`, `FCM_PROJECT_ID`, `FCM_SENDER_ID`, Gradle properties or
  environment variables, never a file in the repository), and the instance that sends (or the relay)
  holds a service account of the same project. Without the values the app builds and runs with push off.
- **Text** comes from the app's strings (`android/app/src/main/res/values/strings.xml`): a title
  and a body for every notification type, named `push_<type>_title` and `push_<type>_body`
  (`internal/push` tests that each type has both). The body may show the ticket number (`%1$s`, the
  only argument); the title gets none.
- **Relay.** The relay register body takes `platform` (`ios` default, or `android`); the platform is
  sealed inside the relay token beside the token and the instance (`p`), so the relay, not the
  sender, decides which provider receives it, and a token sealed before Android existed opens as an
  iPhone's. A relay serves a platform only when it holds that platform's key (`APNS_KEY` or
  `FCM_SERVICE_ACCOUNT`; `PUSH_RELAY_SERVE` needs at least one). The relay sees the instance, the
  type, the number and the badge, never ticket text, as for iPhones.

### Adaptive layout

The window width class (not the device type) chooses the navigation, so folding, rotating and
split screen follow it: under 600 dp a floating glass tab bar with the iPhone's three tabs (Inbox, Notifications with its unread count, Account) and Ollie's button beside it, the other areas one tap away in the scope sheet a header's menu button opens, 600 to 839 dp a navigation
rail with every section, 840 dp and up a permanent drawer 240 dp wide (the web's `--pane-nav`, 15rem)
beside the work panel, the same sections as the web sidebar. Light and dark themes follow the system;
colours are `brand/tokens.css` and the web theme tokens, type is Geist and Geist Mono.

### Daily work on Android

The inbox, ticket view, live chat and notifications follow the iPhone app's behaviour on the same API. Invariants:

- **Email in a ticket** is stored HTML (sanitized by the server) shown in a WebView with JavaScript off, no file or content access, no
  storage, no new windows, no JavaScript interface, a document that carries its own Content Security Policy first, and every
  sub-resource answered by the app. Our own attachment links load; any other image or CSS `url()` loads only after the reader
  asks, for that message, over https, from a public host, as an image type (never SVG), without cookies, referrer or credentials.
  A tapped link opens in a Custom Tab (https), `mailto:` or `tel:` (rebuilt from the address or number alone) and nothing else.
- **Attachments** are saved under the app's cache by id, named by the server's own file-name rules, refused when the first bytes or the
  name say program, and handed on with `ACTION_SEND` or saved with `ACTION_CREATE_DOCUMENT`, with a type the app decided; they are never
  opened by an activity chosen from the file's claims. Uploads are at most 25 MB, 20 files and 25 MB a message, and are judged before they leave.
- **Drafts** (unsent replies and notes) are kept only in the sealed store, per account, ticket and kind, and removed with the account.
- **Replies** are typed text sent as escaped HTML; the client never fills `{{ }}` (the server does when the message is created).
- **A hidden ticket** (a private team's) answers 404 and is shown as gone, never cached.
- **Keyboard**: the shortcuts of `web/src/lib/shortcuts.ts` that apply to lists and tickets.


### Collab, Ollie, contacts and Spaces on Android

- **Collab mail** (`contracts/collab.md`) is memory only on the phone. A private account and its mail are visible to the member who connected
  it alone: the app shows only what the API answers for the signed-in member, keeps none of it in preferences, the sealed store, saved state or
  a cache, and forgets it when the account, the workspace or the session ends. A `404` or `403` on a mail resource is "gone": the conversation
  leaves the list and every cache, and `403 feature_disabled` empties the mail store. Only events of the open workspace are applied, and an event
  is only a reason to ask the API again. The one thing kept is a typed comment or message, sealed per account and conversation like ticket drafts.
- Collab availability comes from `GET /v1/collab` and `403 feature_disabled` (`reason`), never from a plan's name: without it the Mail section,
  the personal sender choice in the ticket composer and the Space rows of mail are absent.
- Inbound Collab mail is untrusted email: it renders only in the sandboxed message view of "Daily work on Android" (JavaScript off, a CSP, a
  request gate, images from other sites per message after a tap, links by `LinkPolicy`); a message without HTML shows its text as plain text. Its
  attachments use the same download (the signed `/v1/collab/attachments/` link, no `Authorization`), name, type and size policy, and are shared with
  `ACTION_SEND`, never opened by type. Connecting a mail account opens the instance's own `/settings/mail-accounts` page in a browser tab.
- **Ollie**: a run streams `text/event-stream`; what the model writes is untrusted text, shown as plain or safe markdown (no HTML, images become
  alt text) and a link in it is judged by `LinkPolicy` when it is tapped. An approval card shows everything that will run (changes, the body,
  the full `arguments`, `external`, `system`, what was left out or shortened) and a change runs only after the explicit tap on it: one request per
  approval, one `Idempotency-Key` per decision, never sent again by the transport; an answer that did not arrive is read back from the conversation,
  an expired or declined card does nothing. Requests carry only what the person asked to send, the page context holds the kind of page and ids and no
  free text, and an AI refusal or usage limit is a fixed line (`ai_off`, `assistant_off`, `ai_balance_empty`, `ai_busy`). Ollie never has mail.
- **Contacts and companies**: names come from the API and are only shown; unsent edits are kept in memory (never in saved state), every id that
  reaches a path passes `^[A-Za-z0-9_-]{1,64}$`, and an address or number goes through `LinkPolicy`. A picture is not fetched on a record's say-so.
- **Spaces** (`contracts/spaces.md`) are saved as the whole list, one save at a time; a failed save puts back only the Space it touched. Everywhere
  and the overview ask only workspaces the person is a member of and use `all_workspaces` realtime events only to ask the API again.

### Knowledge base, wiki and reports on Android

- **What is stored.** Articles, changelog entries, wiki and Pages pages, their comments and the figures of the reports are memory only: one
  `KnowledgeHub` per account and workspace holds them, a switch of workspace or the end of the account forgets all of it, a workspace that is not
  one of the person's memberships is never asked for, and events of another workspace are dropped. The one thing kept is what was typed and not
  sent (an article or entry form, a page's title and text, a comment), sealed in the draft store under its own account and removed after a save, a
  discard or when the account ends. A `404` or `403` on an article, entry, page, comment or database is "gone": it leaves every list, the tree,
  the favorites and the open pane, and its sealed draft is dropped (what a person had typed in a page that turned out gone stays in memory for
  one "Copy my text" and nowhere else). Search words and filters are never kept.
- **Stored HTML** (article and entry bodies, wiki pages, comments) renders only in the sandboxed document view of "Daily work on Android":
  JavaScript off, no file or content access, a CSP with no frame or script, every sub-resource answered by the app's own fetcher. Only the
  instance's own attachment links (`/v1/attachments/`, `/v1/collab/attachments/`) load at once; other https images wait for a tap per document.
  A link to a page of the instance (`/wiki/<id>`, `/pages/<id>`, `/kb/articles/<id>`, contacts, companies) stays in the app by its validated id;
  everything else is judged by the link policy. The blocks the view cannot draw (files, media, bookmarks, embeds, equations, subpages,
  databases, ticket lists, synced blocks) are rewritten to a link or a line of text by a bounded one-pass reader, and a canvas page is drawn on
  a Compose Canvas with every card as text.
- **Editing.** A body is edited as a small strict markdown only when the stored HTML converts to it and back **without losing text**. These
  normalisations are the only ones, and none removes text: `<b>` and `<i>` become `<strong>` and `<em>`, `&nbsp;` and runs of spaces become one
  space, empty paragraphs and blank lines are dropped, and a link's `rel` and `target` are dropped. A link is kept only for `https:`, `mailto:`,
  `tel:` or an app path (`/…`); a stored body with any other link (`http:`, `javascript:`, …) is read-only, and an address typed in the editor
  with another scheme keeps its text and loses the link. An update sends a body **only when the markdown text changed** (never the stored HTML
  back, and never for a body the editor cannot carry): these routes carry no version, so a stale body would undo a teammate's edit. A body with anything else (a table, an image, wiki blocks) is read-only on the phone with "Edit on the web";
  there is no HTML text field and no WebView for editing. A page autosaves (`PATCH` with the version it edited, a `409` reads the page first and
  asks, no unkeyed request is ever sent again by the transport); a save, a draft and a delete are bound to the account and workspace they were
  started under and run in the app's own scope, so leaving a screen cancels none.
- **Trash and Undo.** Moving a page to the trash and restoring it are `POST`s with one `Idempotency-Key` per action. Nothing leaves the tree before
  the answer; Undo restores exactly the page that was trashed (its token names the page, the account and the workspace) and nothing else.
- **Reports.** The figures are what `GET /v1/reports/overview` and `/v1/reports/agents` answer; nothing is counted, averaged or read from the ticket
  list. The only derived number is the change against the period before (two API reads). Charts are drawn on a Compose Canvas, each with a text
  description and its values as a table one tap away.

### Settings on Android

The Settings section is a list of pages beside the page (list-detail on a wide window, the list then the page on a phone). The person's own pages come
first with Account on top (the panel where accounts are switched, added and ended), then the workspace's groups, as far as the role and the workspace
answer: a page is listed only when it is built, its read need is met, Tickets is on for the ticket pages, and AI or Collab is on for the pages that need
them. Nothing is gated on a plan name. The selected page is its catalog id (`me/profile`, `ws/members`) and nothing else is saved; what is typed lives in
memory (a saved reply's body is the one long text kept, sealed under the account, the mode, the target and the workspace).

- **Secrets shown once** (an API key, a webhook signing secret, the authenticator seed with its QR code, recovery codes, an invitation link) go from the
  answer to a full-screen overlay at the root of the window, never to a store's state, a result, a log, an intent or saved state. The activity window is
  flagged secure (and the recents thumbnail off on API 33 and up) only while the overlay is up. Dismissing, ending the account, signing out or switching
  workspace drops every reference the app holds at once (a JVM string cannot be overwritten, so "no reference is kept" is the claim, and the tests assert
  exactly that). A secret is tagged with the account (and, for a workspace's, the workspace) that asked for it, and the overlay refuses a tag that is not the
  open one: a request answered after a sign-out or a switch shows nothing, and says so in a fixed line (for recovery codes: two-factor is on and the codes were
  not shown). A trip to the background keeps the secret for five minutes at most (an authenticator app is another app, so turning on two-factor on one
  phone needs the seed to outlive a visit to it): the time counts from the later of the app leaving and the secret arriving (a secret that arrives while the app
  is away gets the same five minutes), on a monotonic clock, and a timer that did not run or a clock that went back never keeps it; the window stays flagged secure
  the whole time it is up. Copy is the person's own tap (recovery codes also have Copy all); the clip is flagged sensitive and cleared after 60 seconds and on
  dismissal. The app remembers only that it copied (a flag and a time, never the text) and clears a clip only when it can read it and it is the one the app made
  (its label and the time it was made): on Android 10 and up the clipboard is readable only by the window with focus, so an unreadable clip is never cleared
  blind (it may be the code the person copied from an authenticator app) and is tried again when the window has focus, a few times at most. The code that turns
  two-factor on is sent from the container's scope and the recovery codes it returns are always shown to the account that asked. The `otpauth://` address is drawn
  as a QR code in memory and is never put in an intent, a link, a file, the clipboard or a log.
- **Sign in again** (`reauth_required`, `mfa_required`): every sensitive change goes through one wrapper that runs the action, asks for the password (or a
  passkey, then the code) only when the API answers one of those two codes, and runs the same closure again. The server stores the answer to a request that
  carries an idempotency key and replays it, so the refusal that asks for the sign-in is never retried under its key: the action's keys are reset when that
  answer comes and the retry is a new request, while a failure that is not a step-up answer (a timeout, a 5xx) keeps its key. The prompt belongs to the
  account and the workspace it was raised under and is dropped if either changes, after three minutes without an answer, and when the last screen that could show it
  leaves (the store that waits for it is released); of a retry and a dismissal that race for it exactly one happens; the retry runs in the container's scope, so leaving a screen cannot cancel
  it, and it asks again whether the account and workspace are still the open ones before it sends. A sign-in that is for another person (a passkey of another
  account) is ended on the server and refused, and the open session is not touched. `mfa_required` on an account that still has no two-factor after its profile is read again is not a prompt: the
  person is told to turn two-factor on first. A dismissed prompt leaves the old state; nothing a step-up action changes is shown before the server accepted it.
- **Roles**: the role from `/v1/me` decides which controls are drawn (the member rules: owners change anyone but themselves, admins manage agents and
  viewers, only the owner grants admin); every write still goes to the server, and a `403 forbidden` removes the control with a fixed line. A `403` that only
  asks for a sign-in, or says a product is off, is never a refusal.
- **Destructive and owner-level actions** (delete account, delete workspace, transfer ownership, remove a member, revoke a key, delete a webhook) confirm in
  the app with what will be removed, the workspace name typed for the heaviest, a key per attempt where the API takes one, and no change until the server says
  yes; a `404` on a delete is success and removes the row everywhere.
- **Web pages** (email design, import, provider setup, rich signatures, payments): a Custom Tab on the instance's own app origin, the path built from the
  catalog, never from text an answer carried. Billing is read only in the app: no card is collected and no invoice or checkout address is opened.
- **Logs** (audit log, an API key's recorded requests, webhook deliveries) are read-only plain text: control and bidirectional characters removed, bounded,
  no links, no HTML.
- A link `settings/<path>/<id>` opens the page, and on the webhooks and members pages it opens that record once the list is read: the id is checked, stamped with the
  workspace and forgotten with it, used up whether the record was found or not, and a person who may not edit gets no form from it.
- **Forms of the Inbox settings** (labels and their groups, custom fields, SLA policies, assignment, triage, business hours, automations, the workspace's AI settings, integrations)
  run on one typed form engine. A field has one type (text, switch, whole number, decimal, one of a list, several of a list, the id of another record, rows) and is sent as
  JSON of that type, never as text. An update carries only the keys the person touched whose value differs from the record's; `null` goes only for a field that can be none and
  was cleared; a key the server accepts only when a record is made (a custom field's type, entity and key) is not in an update at all; a list the server replaces whole (a
  field's options, assignment rules, business hours) is sent whole and only after it was read again, and if somebody else changed it since the form was opened nothing is sent
  and the form starts again from what is there. What the server would refuse (a range, a pattern, a combination such as call conditions on another trigger) is said before
  anything is sent. Reordering waits for the server and then reads the list again. A record that is gone leaves every list. The rules of an automation (its conditions and
  actions) are read-only text on the phone and are made and edited on the web; so are email design, import and connecting a product (the integrations' sign-in
  address is a third party's and is never opened from here). The provider key of the AI settings is typed in a password field, goes through the sign-in check, and is
  cleared from the form the moment it is sent. The starter Space is chosen from the person's own Spaces. A contact's or company's photo is sent to the workspace the record was
  opened in; it shows on the web and in the iPhone app, and this app draws initials only.
- **Keyboard**: Escape closes the record a page has open, then (on a phone) the page, and inside a text field it only leaves the field; every settings page is in the
  command palette for the person who may open it.
- **Channels settings** (mailboxes, brands and widgets, routing, phone, support channels) use the same engine, with these rules. A mailbox's sender name and format, team, brand
  and on/off, and the servers and passwords of an IMAP or SMTP mailbox are edited here; adding a mailbox, connecting Google or Microsoft, and the signature and auto-reply are
  the instance's own web page (the provider's sign-in address is a third party's and is never requested or opened). A password, a phone provider's credentials and a support
  channel's credentials are typed into write-only boxes: never read from a record, never in saved state or a log, blanked in the form as they are sent, sent through the sign-in
  check, and dropped with the store when the workspace changes; a mailbox change that touches the connection carries `verify`, and an untouched or emptied password box is
  never sent (a blank would clear the stored one). A new widget is made from its name, brand and team only (the server fills every setting), its install snippet is the server's
  own text shown as plain text, and its identity secret is shown once on the secure overlay for the account and workspace the request was made under (rotating it asks the API's
  owner-level sign-in and ends the old secret at once). A phone connection's webhook address can end with a secret, so for every provider it is cut out of every record the app
  keeps and is shown only on the secure overlay. A support channel cannot be renamed alone (the server validates the whole credential set with the provider on every change), so
  renaming asks for the credentials again. Routing rules are switched, renamed, moved (every rule id goes back, and the server's three stale-order refusals read the list again) and
  deleted here; their conditions are plain text, and making a rule or its conditions is on the web. A brand with mailboxes and the default brand cannot be deleted.
- Not built in this release: history import and addresses of a mail account, portal sign-in, widget order (there is no reorder endpoint: the positions are a PATCH of each widget),
  bot pictures, bot randomize, the model pickers of the AI settings, and the sidebar editor (the sidebar order is arranged on the web and in the iPhone app; this app's sections are
  fixed). They stay on the web. What the W6b wave built, and what it left on the web, is in "Carried settings" below.
- **Agent settings** (bots and the bot look, behaviour, knowledge, procedures, tools, playground, tests) use the same engine, with these rules. Every one is for admins and
  needs AI on; Behaviour decides from its own read (AI off in the workspace, no AI provider on the instance, `403` and a failed read are four different lines), never from a guess. Text the server
  would clean (names, topics, instructions, a procedure's "when", a test's messages) is checked here with the server's own character rules, so what is refused is said before
  anything is sent and what is cleaned is shown as it will be kept. A bot's look is drawn from the same scene the web draws (a shape, two colours, eyes and a mouth, by byte-for-byte
  parity with the server's fixtures); nothing is loaded from a web address and a picture look is drawn as the built look. The bot that answers by default and a bot in use cannot be
  deleted. Behaviour is one record: there is nothing to create or delete. A whole list (channels, topics, bot ids) is sent whole after a fresh read, and if somebody else changed
  it nothing is sent. A new record sends an emptied list whose server default is not empty as `[]` (a procedure with no channel ticked is "only when an automation runs it", never the server's
  default of chat and email). A failed or cut playground turn takes its unanswered question out of the history, so sending it again sends it once. A prompt, instructions, a conversation, an answer or a teammate's question is kept in the screen's memory only: never in saved state, a log or a link.
  Answers and reasons from the server are shown as plain text with their markup removed; an address in them is neither opened nor made a link. A tool server's credentials are
  write-only boxes keyed by the server and the workspace, blank on every send, and never in saved state, a log or the text of an object; adding a server asks the API's sign-in
  check and can take about twenty seconds, during which nothing else is sent for it. The server's own sign-in address (`oauth/start`) is never requested, and a token typed for a server that signs in with OAuth is refused before it is sent. The playground and a test
  run answer with the agent and spend AI balance: one request at a time, a test run is asked for with a confirmation that says so, and the cost shown is the server's figure.
  The playground's answer streams over server-sent events and is never sent twice; leaving the page stops it. Files for knowledge and tests of a tool are on the web. A website's document is left out of later reads; a file's document is removed.

- **Carried settings** (the Agent overview, agent-to-agent, mail accounts, inbox categories, a widget's topics, offsets and file types) use the same engine and the same rules, and each decides from its own read: a read that failed is an error line with its own Try again, never zeros, "off" or "none". [tests: AgentOverviewStoreTest, PeerStoreTest, MailAccountsStoreTest, CategoriesStoreTest]
  The **Agent overview** (admins, AI on) shows the figures of a range of 7, 30 or 90 days ending today as the server sends them (the cost is the server's `usd`, never computed here), the setup checklist in the app's own words by step id (the server's `href` is never read or opened; a step opens only a page that is in the menu), the by-day and tools tables, the knowledge gaps, and the replies that need a look: open the ticket, dismiss (the row leaves the list only after the server answered, or said it is gone) and improve an answer (saved as a snippet and optionally a test; one attempt keyed by a salted digest so no typed text sits in a key). The chart, the agent-off notice and the by-channel split are not built. [tests: AgentOverviewStoreTest, AgentOverviewPagesTest, OverviewRulesTest, AgentInvariantsTest]
  **Agent-to-agent** (a member's own sharing, Mail and AI on) tells four states apart from its own read: the read failed, Mail is off, the workspace has not allowed it, and the settings. Edits are a draft; Save sends the whole settings (a PUT replaces them), the person is never in their own audience, only accounts with their own choice are named, and a text left untouched is sent back exactly as stored. What teammates asked and what the agent answered is plain text in memory only; the only routes asked are the caller's own. [tests: PeerStoreTest, PeerRulesTest, PeerPagesTest, AgentInvariantsTest]
  **Mail accounts** (members, Mail on) list the accounts the server lists for the person and nothing else: a private account and its mail are visible to its owner alone, admins included. `manage=true` is asked only for an admin and only adds the shared accounts whose owner left; a private account of another member is not shown even if it arrives; no mail, thread, signature or provider error text is read. A member changes only what `can_manage` allows (name, colour, private or shared with everyone, teams and people, reply all, tracking what needs action while shared), sending only changed keys; a shared audience always carries back the pending invitations of the last answer, because the server replaces the whole audience. Sync now and Disconnect (after a confirm that names what leaves opendesk and what stays at the provider) are the other controls. Connecting, signing in again, the signature, the display name, the default address, out of office, addresses and history stay on the web. Sync now is offered only where the server would allow it (an account with an owner, or shared with everyone or with the person), and a form changes only what the person touched, judged against the row it was opened from, so an account whose sharing changed elsewhere meanwhile is never re-shared or narrowed by a save of a colour. [tests: MailAccountsStoreTest, MailAccountRulesTest, MailAccountPagesTest, CollabSettingsInvariantsTest]
  **Inbox categories** are read by every member and changed by admins as whole sets (2 to 10, primary first and never moved or removed, names unique, a description the app cuts at 300 characters before it sends it, since the server refuses a longer raw text, keys kept for existing categories and left out for new ones); the workspace default and a team's own set each have a Save and a confirmed removal, the order of the teams is sent whole and a stale order reads again, and `locked` is sent only when the admin changed it. Suggesting categories, an account's own categories and sender rules, and the Gmail-categories mode stay on the web. A preset is offered only while its key is unused, and a repeated key is refused here. [tests: CategoriesStoreTest, CategoryRulesTest, CategoryPagesTest, CollabSettingsInvariantsTest]
  A widget's **topics** (at most 8, a label of 2 to 40 characters with its whitespace collapsed as the server collapses it, a team or none, ids kept for stored topics and left out for new ones), **offsets** (0 to 200) and **file types** (the server's catalog of 26, checked against the Go file by a test that fails when the file is missing; none chosen means any file except a program or a script, and the types are shown only while files are allowed) are sent whole or alone, never with unchanged keys. [tests: WidgetExtrasStoreTest, WidgetExtrasPagesTest, FileTypesTest]
  None of these pages is in the demo for any role. [tests: SettingsCatalogDemoTest]
- **Channel destinations, brand pictures and mailbox create** (W6c; admins) use the same engine and rules; each decides from its own read and a failed read is an error line, never "none" or "off". [tests: SupportDestinationsStoreTest, BrandImagesStoreTest, HelpDomainStoreTest, MailboxCreateStoreTest, ImageUploadTest]
  **Support channel destinations** are a section under each connection: the channels its tickets are mirrored to. Adding one picks a channel the provider lists (the server reads it with the stored credentials; a failed list is an error line, a channel that already has a destination is told and not offered), an optional public team and priority and whether notes are mirrored; every other key is left out so the server's defaults apply and the edit form then shows them. A change sends only what changed: route or copy, what the threads show (the five names, whole, in the server's order), who may act (agents and admins, admins only, or chosen people who are agents or admins; admins only carries an empty list in the same request because the server refuses admins with a stored list) and the agent's summary, warnings, personality and length. The conditions of a route are shown as a count and edited on the web: they are never sent (a change replaces them whole). A duplicate channel, or a second route with the same team and priority where neither has conditions (the app sees only how many conditions a route has, so two routes with conditions are left to the server, as Go compares them), is told before anything is sent and the server's two conflicts are said in the app's words. A form is judged against the row it opened from: a change somebody else made while it was open is never sent back with its old value, and Save is on only after an edit of the admin's own. A personality keeps its line breaks. Remove asks first and says nothing is deleted at the provider. [tests: SupportDestinationsStoreTest, DestinationRulesTest, SupportDestinationPagesTest, ChannelsInvariantsTest]
  **Brand pictures and the help center address** are a link per brand. A picture (logo, help center logo, help center icon) is chosen with the system picker for the account, workspace, brand and slot it was asked for (an answer after any changed is dropped), read at most 25 MB, refused before any pixel is decoded when its header says above 8192 pixels a side or 50 million pixels, decoded straight at its final size (at most 1024 on the long side, never below 16 on the short side, not cropped), written again (a PNG only when a pixel is transparent, else a JPEG, so no location or camera data goes with it) and sent as one upload; a brand picture's address is never requested or shown (a slot says Set or Not set). The address is checked for its shape only (the public-suffix and own-host rules are the server's, its `422 hostname_invalid` and `409 domain_taken` are said in the app's words) and is sent as typed, lowercased: a name with non-ASCII letters is never converted here (the platform's IDNA2003 would turn a sharp s into "ss", another domain), the server maps it; the state is the server's: **Active is said only when the server's status is active**, never from the records' marks; the two DNS records are plain text with a copy button each (flagged sensitive on the clipboard) and are never logged or saved. [tests: ImageUploadTest, BrandImagesStoreTest, HelpDomainStoreTest, HelpDomainRulesTest, BrandPicturesPagesTest, SettingsInvariantsTest]
  **A new mailbox** (Mailboxes page) receives by forwarding or IMAP and sends over SMTP or through opendesk; what is offered is the server's own answer (`connect-options`, a failed read is an error line); Google and Microsoft mailboxes are connected on the web. Every key the form draws is sent explicitly (the kinds, host, port, security and sign-in name) and the request always asks the server to sign in to the servers first, so a refusal saves nothing. The passwords are write-only boxes that are blanked when sent, never in state, a log, a saved value or an idempotency key (the key is a digest of the body under a salt the store made), the store sends one request per tap and never retries a refused sign-in, and a refusal keeps what was typed except the passwords. The server's plan limit, a duplicate address and its refusals of IMAP or of sending through opendesk are said in the app's words; a created mailbox says what happened by its kind (a sign-in is claimed only for the IMAP or SMTP server that accepted it; a forwarding mailbox is told to forward its mail) and a forwarding mailbox shows its forwarding address as plain text with a copy that is flagged sensitive (the address carries the mailbox's token). A picture that is turned away because another change is running, or a remove that is, is said and never dropped or closed in silence; a picture is read and decoded off the main thread. [tests: MailboxCreateStoreTest, MailboxCreateRulesTest, MailboxCreatePagesTest, ChannelsInvariantsTest]
  None of these is in the demo: the demo backend answers 404 to every one of their routes. [tests: DemoBackendTest.noRouteOfTheChannelItemsIsServedWithAnyMethod, SettingsCatalogDemoTest]
  Not built (they stay on the web): editing the conditions of a destination, its message limit, detecting a mailbox's servers, the portal sign-in of a brand, and the exact limits that need the public-suffix list (a domain that is itself a registrable domain is refused by the server, not here). The refusal text of a failed sign-in is the app's fixed line: the legs and the cause the server names are in a problem body the shared API client does not keep, and changing the client was out of scope.

### Demo, accessibility and release on Android

Each claim ends with the tests that back it (`DocsClaimsTest` fails for a claim whose test class does not exist).

- **Demo mode.** The first-run sign-in screen of a phone with no account offers "No account? Try the demo" (never over a signed-in app or an add-account sign-in). The demo is a second container built from its own environment: its transport is an OkHttp interceptor that answers from an in-process backend and never continues the chain, with a DNS and a socket factory that fail if anything asks them; its stores are in memory with a key made for the run; it has no Keystore key, no app data file, no Firebase and no real socket; no link, push or browser return is acted on and its links open nothing. The real container is never given demo data and has no API that takes a demo value; leaving the demo closes its scope, backend and cache folder, and a process restart starts the real app (the demo is never saved; a demo cache folder a process death left behind is swept at the next start). The demo never starts Firebase even in a build that has the Firebase values, and it saves or shares no file. The container takes its environment once, in its constructor (read from the compiled class). The demo holds the data of one workspace: a request for its second membership answers 404. A real push and its action buttons always belong to the real container. [tests: DemoNoNetworkTest, DemoIsolationTest, DemoSessionTest, DemoLinksTest, DemoEntryTest, DemoFrameTest, RealEnvironmentTest, ForegroundFollowsItsContainerTest, DemoBackendTest]
- **What the demo covers.** The member is an agent, so the app's own role gate draws no admin control. Complete (each section is rendered for real over the demo's backend with no unserved route, no error row and no spinner left, `DemoSectionDriveTest`; and every control of the ticket screen is tapped over it, below): the inbox, a ticket with its thread, reply and note, a new ticket, and every control of the ticket screen (the details pane's pickers and quick actions including snooze, merge and delete, a side conversation, the composer with its preview, saved replies and send-and-solve, a message's edit, delete and take-back, and the inbox's bulk bar with solve, assign, status, priority, assignee, team, label, spam and delete), each served with the Go handler's rules (the list and bulk-by-query form too: a saved view, every `*_not`, `untagged`, severity, `team_id` with `mine` and `none`, labels by name; a patch with an unknown status or priority is a 422) (`DemoTicketControlsWalkTest` taps every actionable node it draws and fails for one it never taps; four dialogs that hold a text field cannot be driven by Robolectric and are driven through the same container's store), notifications, contacts and companies, the knowledge base with its changelog (articles, collections, forms), the wiki and Pages (trees, pages, favorites, the trash, comments, and page editing with its autosave), reports, and the settings: the person's own pages (Account, Profile, Appearance, This device, Notifications, Saved replies, Views, Keyboard shortcuts, About) and the workspace pages an agent may read (General, Members, Teams, Labels, Custom fields, SLA policies, Business hours). The backend answers in the shapes of the Go handlers (a keyed `POST` replays its answer, a refusal carries a code, a stale wiki version is `409 page_changed`, every admin write is `403 forbidden`) and publishes the events a write would publish, in process. The settings menu is the real role gate narrowed to that list (it never adds a page): no Security, Developers, Billing, Integrations, Mailboxes, Agent or Audit log page, no secret and no admin control; the Account page is the demo's own with the one way out, "Exit demo". The demo sends no email, so the "send a test email" answer is refused with a code. Hidden in the demo (not built there): Spaces, Ollie and Collab mail. Unlike the iPhone demo, which is debug-only, it ships in release (Play review). [tests: DemoTicketActionsTest, DemoTicketControlsWalkTest, DemoSectionDriveTest, DemoWalkFilterTest, DemoTicketsAreaTest, DemoDirectoryAreaTest, DemoKnowledgeAreaTest, DemoSettingsAreaTest, DemoInboxWalkTest, DemoTicketWalkTest, DemoContactsWalkTest, DemoNotificationsWalkTest, DemoKbWalkTest, DemoWikiWalkTest, DemoWikiEditWalkTest, DemoReportsWalkTest, DemoSettingsWalkTest, DemoSettingsMenuWalkTest, SettingsCatalogDemoTest, DemoAccountPageTest, DemoCoverageTest, DemoSeedTest, DemoBackendTest]
- **Accessibility.** Every tap goes through one modifier that gives a role and a 48 dp footprint; a screen has a heading; an error line is an assertive live region; a busy mark is named, announced as waiting with no figure, and still when the system removes animations; a chip that can be on or off says which (`Chip` publishes selected, `ActionChip` is a plain button), and a chip keeps its 48 dp touch target and footprint but is drawn at its own, smaller size (`chip-pill`), and the audit fails for a listed choice control (Notifications' Unread, the Contacts, Knowledge base and Wiki tabs) that does not. The audit (the settings screens without the demo marker's heading) walks the sign-in screens, the workspace picker, the demo marker, the demo account page and the demo-complete screens (inbox, a ticket, notifications, contacts, the knowledge base and an article, the wiki and a page, reports, the settings menu, Members and Profile) at 360, 600 and 840 dp, in light and dark, and at font scale 2.0 on the narrowest and widest. Not covered: TalkBack itself, clipping of text at font scale 2.0 (Robolectric does not measure glyphs), dialogs, the settings pages other than Members and Profile (their data and controls are walked by `DemoSettingsWalkTest`, their semantics are not audited), the forms (an article, an entry, a wiki page's editor), and the screens the demo does not have (Spaces, mail, Ollie). [tests: SemanticsAuditTest, ScreensAuditTest, A11ySourceTest, ReducedMotionTest, ChipSemanticsTest]
- **Colour.** The app draws the web palette with these Android-only differences, for contrast: the muted text grey `fg3` is darker (light `#606060`, dark `#A0A0A0`), the green and amber have text tones (`okText`, `warnText`), the violet is a little darker in light and lighter in dark, and the scheme's outline is the muted grey. A pill's tint is 6% of its colour, and every tone has 4.5:1 on its own tint over the panel, a raised card, a sunken area, a hovered row and a selected row. Every text role has 4.5:1 on every ground and controls and graphics 3:1, in both themes (computed from the tokens, not from pixels). The semantic tints (status, priority, severity, channel, role, labels, avatars, notification kinds) are the iPhone app's fifteen hues (`Hues.kt`): a solid, a 10% wash and a text colour pulled toward the ink, and every hue has 4.5:1 for its text on its own wash over every ground. No literal colour outside the design system except a QR code and a wiki canvas card. [tests: ContrastTest, NoHardCodedColourTest, TokensParityTest]
- **Resizing and state.** The activity absorbs rotation, folding, resizing and the theme without being recreated. If it is recreated, the selected section and the page and record ids come back, and nothing a person typed or the workspace holds is saved in the saved state. [tests: ReleasePolicyTest, StateRestorationTest]
- **Release.** The release is minified and its resources shrunk; it is not debuggable; it has the permissions in `android/play/permissions.md` and no others; it allows no cleartext and no user-installed certificate authority; nothing the app stores is in a backup or a device transfer; only the launcher activity is exported (the libraries' exported components are permission-protected). `android/scripts/check-release.sh` (its file checks are `check_release.py`, run on made-up input by `CheckReleaseScriptTest`) checks the built release for these, for the version and SDK levels, that every kept model keeps its generated serializer (enums, objects, sealed parents and generics need none) and that the models the app decodes survive, that the manifest's classes survive R8, that no exported activity alias or library component is open, and the uploaded bundle's own manifest (version, debuggable, backup, cleartext). With `CI` set a check that cannot run (no aapt2, no mapping) is a failure. The Play job inspects the signed build it uploads, with its Firebase values, before the upload. It cannot show that a minified build runs (that needs a device). The Play upload runs only for a version tag and only when its five secrets exist, and no run line holds a secret expression, traces, dumps the environment or prints one. [tests: ReleasePolicyTest, WorkflowPolicyTest, CheckReleaseScriptTest, DocsClaimsTest]
- **Not built in this release:** the Spaces and Ollie sections and Collab mail in the demo, and what "Carried settings" above lists as staying on the web.

## Web Push (browsers)

Browsers receive notifications over Web Push (RFC 8030, 8291, 8292) while no opendesk window is
focused, the tab is closed included. Nothing needs configuring: the instance's P-256 VAPID key pair
is derived from `AUTH_SECRET` (HKDF-SHA256, info `opendesk-web-push-vapid/v1`), so changing
`AUTH_SECRET` ends every browser subscription, and browsers subscribe again on their next visit.
`GET /v1/auth/config` serves the public key as `web_push_key`. The VAPID contact is the API URL
when it is https, else the `MAIL_FROM` address.

| Method | Path | Notes |
| --- | --- | --- |
| PUT | `/v1/me/web-push` | `{endpoint, keys: {p256dh, auth}}` (a `PushSubscription.toJSON()`) → 204. User sessions only. An https endpoint and keys of RFC 8291's sizes, else `422`. Upserts by endpoint and binds the subscription to the calling session, replacing the session's earlier one. Rate limited per user |

- Like a phone, a subscription lives exactly as long as its session: ending the session (logout,
  revoke, password change, refresh token reuse) deletes it, and deleting the user or the session
  row cascades. Endpoint and keys are sealed with `CREDENTIALS_KEY`; the endpoint is hashed for
  lookup.
- `hd.Notify` enqueues the push job for users with a phone or a subscribed browser. The worker
  sends browsers the notifications whose type has the `desktop` channel on, unless notifications
  are paused. The payload is encrypted for the browser (aes128gcm), so it carries text:
  `{id, workspace_id, title, body, url}`, where `title` is the heading the notification's email has,
  `body` is `#<number> <subject>` on one line of at most 120 characters (empty without a ticket),
  and `url` is the email's link into the workspace. `TTL` is one day, `Urgency: high`.
- A push service answering `404` or `410` deletes the subscription. Endpoints are reached through
  the SSRF guard (`internal/netsafe`), like webhooks.
- The web app (`web/src/lib/webPush.ts`) registers `/sw.js` and subscribes once the person has
  allowed notifications (Allow notifications in the notification settings, or a permission given
  before), then saves the subscription on every app start, so a new session gets it. A
  subscription made with another key is replaced. The desktop app never subscribes.
- `/sw.js` shows every push, tagged with the notification id, so the notification the open page
  shows and the pushed one replace each other. When an opendesk window is focused (it shows its
  toast), the push is closed as soon as it is shown: browsers expect each push to show one. A click focuses an open window and navigates it to `url`, or opens one.
- `/manifest.webmanifest` lets browsers install the web app (standalone window, the app icons).

## Desktop shell

- One `BrowserWindow` per instance origin, loading `<app origin>/`. Context isolation,
  sandbox, no Node in the page. Navigation outside the instance's app and API origins opens
  in the default browser. Permissions are granted only for notifications and clipboard.
- User agent suffix `opendesk-desktop/<version>`. The page sees `window.opendeskDesktop`
  (preload, `contextBridge`):

```ts
interface OpendeskDesktop {
  version: string; platform: "darwin" | "win32" | "linux";
  notify(n: { id: string; title: string; body?: string; path?: string /* app path to open */ }): void;
  setBadge(count: number): void;
  oauth(startUrl: string): Promise<{ code: string; verifier: string } | { error: string }>; // runs the native OAuth flow
  openExternal(url: string): void;     // https only
  switchServer(): void;                 // back to the server picker
  onNavigate(cb: (path: string) => void): () => void;  // deep links and notification clicks
  update: {
    state(): UpdateState;
    onChange(cb: (s: UpdateState) => void): () => void;  // every change, progress included
    restart(): void;                      // quit and install; only when ready
    check(): void;                        // look for an update now, quietly
    channel(): "stable" | "beta";
    setChannel(c: "stable" | "beta"): void;  // also the "Get beta updates" menu item
  };
}

type UpdateState =
  | { status: "idle" }                                   // up to date, or not checked yet
  | { status: "checking" }
  | { status: "available"; version: string }             // found; the download starts at once
  | { status: "downloading"; version: string; percent: number }  // 0..100, whole numbers
  | { status: "ready"; version: string; notes_url: string }      // installs on restart or quit
  | { status: "error" };                                 // the last check or download failed
```

- The web app, when `window.opendeskDesktop` exists, sets `<html data-desktop="darwin|win32|linux">`
  and: shows OS notifications through `notify` when the window is not focused (the toasts
  stay for the focused window) and the type's `desktop` channel is on and notifications are not paused, keeps the badge equal to the bell's unread count, the unread rows the bell lists (every shown workspace's for someone in several; not a ticket notification of a workspace with Tickets off, which the bell does not list). Reads and removals elsewhere arrive on `user:<uid>` as `notification.read` and `notification.deleted` (contracts/events.md), and the bell's lists are fetched again on focus, when the page shows again, when the network or the realtime connection comes back, and every 5 minutes in the background, so the badge is always recomputed from the server, never only incremented. Main clears the badge when the window starts loading another document, its page crashes or it closes; the next page sets its own,
  runs OAuth sign-in through `oauth`, opens mailbox and integration connect flows with
  `openExternal`, and lays itself out for the window chrome (translucent sidebar, inset
  content panel, drag regions, room for the macOS traffic lights).
- Without the shell, the web app shows the same notifications through the browser's
  `Notification` once the person has allowed it (Allow notifications in the notification
  settings), under the same rules; a click focuses the tab and opens the notification's path.
- Window: macOS `titleBarStyle: "hiddenInset"`, `vibrancy: "sidebar"`, transparent page
  background behind the sidebar; Windows 11 `backgroundMaterial: "mica"`; Linux opaque.
- Deep links: `opendesk://auth/callback?…` (OAuth), `opendesk://open?path=/inbox/mine/<ticket_id>`.
- Updates: `electron-updater` from GitHub Releases, checked at launch and every 6 hours,
  downloaded in the background. A `v*` tag builds the server and desktop from the same
  commit, publishes their files together with signed checksums, then refreshes the rolling
  `desktop-latest` release, which is the feed installed apps read (generic provider).
  A `desktop-v*` tag also supports a desktop-only release, never marked Latest:
  - Channels: stable reads `latest.yml`, `latest-mac.yml`, `latest-linux.yml`,
    `latest-linux-arm64.yml`; beta reads the same names with `beta`. Every prerelease
    (`v1.2.3-beta.1` or `desktop-v1.2.3-beta.1`) publishes only the beta files and their installers. A stable
    version publishes both, so beta users get any stable version newer than their beta
    (unless a newer beta is out, which then keeps the beta files).
  - Downgrades are never allowed. Someone who turns beta off keeps their beta version until
    a stable version passes it. The channel is stored in the app's settings; a prerelease
    build starts on beta.
  - The page gets the state through `update` and, when `window.opendeskDesktop.update`
    exists, shows a small banner while an update downloads and when it is ready ("opendesk
    1.3.0 is ready. Restart to update", with What's new opening `notes_url` through
    `openExternal`). The shell also shows an OS notification when an update is ready, and
    the app menu has Check for updates (or Restart to update) and Get beta updates.
  - Always the newest version, in one step from the running one. While an update waits for
    a restart the checks go on; a newer one downloads behind it (the banner keeps saying the
    ready one) and replaces it once installable, on macOS once Squirrel.Mac has staged it.
    Restart to update looks once more (up to 8 s) and, when a newer version is out, shows its
    download and installs that instead. A failed newer download leaves the ready one to install.
  - Stable downloads, at fixed names on `desktop-latest` (linked from
    `opendesk.sh/download`): `opendesk-mac.dmg` (universal), `opendesk-windows.exe` (x64 and
    arm64), `opendesk-linux-x64.AppImage`, `opendesk-linux-arm64.AppImage`,
    `opendesk-linux-amd64.deb`, `opendesk-linux-arm64.deb`, and `version.json`:
    `{ "version": "1.3.0", "date": "<ISO 8601>", "notes_url": "<the versioned release>" }`.

## Configuration

| env | where | meaning |
| --- | --- | --- |
| `APP_ATTEST_APP_IDS` | API | comma-separated `TEAMID.bundle` app ids whose App Attest proofs are accepted; empty turns App Attest off |
| `APP_ATTEST_DEVELOPMENT` | API | also accept development-environment attestations (debug builds) |
| `APNS_KEY`, `APNS_KEY_ID`, `APNS_TEAM_ID`, `APNS_TOPIC` | API | APNs token auth; with a key, push = direct |
| `PUSH_RELAY_URL` | API (self-hosted) | relay origin; without an APNs key, push = relay |
| `PUSH_RELAY_SERVE` | API (Cloud) | serve `/v1/push/relay/*` (needs an APNs key or an FCM account) |
| `APPLE_APP_IDS` | Pages build | app ids written into `apple-app-site-association` |
| `FCM_SERVICE_ACCOUNT` | API | Firebase service account key (JSON or base64 of it); with it, Android push = direct |
| `ANDROID_APP_PACKAGE`, `ANDROID_APP_FINGERPRINTS` | API (self-hosted) and Pages build | the Android app's application id and its comma-separated SHA-256 signing-certificate fingerprints (`AB:CD:…`, 32 pairs), written into `/.well-known/assetlinks.json`; both or neither, no defaults |
| `APPLE_BUNDLE_IDS` | API | comma-separated bundle ids (`de.swovo.opendesk` for the fork's app) whose Sign in with Apple identity tokens are accepted; empty turns native Apple sign-in off |
| `APPLE_SERVICES_ID` | API | the Services ID the web and desktop sign in with; with the key below, lists `apple` in `providers` |
| `APPLE_TEAM_ID`, `APPLE_KEY_ID`, `APPLE_KEY` | API | the Sign in with Apple key (PEM `.p8`): signs the client secret that redeems codes and revokes tokens. Needed for the web flow and for revocation |
