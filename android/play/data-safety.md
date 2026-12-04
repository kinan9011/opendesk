# Data safety answers

Derived from what the app does. Each row names the file that makes it true, and `DocsClaimsTest` checks that every table row ends in a file that exists (or `none`, a claim of absence) and that each test class named here exists. These are the answers to give in the Play Console form; the maintainer confirms them there (BLOCKED_ENVIRONMENT: the form is filled in the Play Console).

The app talks only to the opendesk server the person chose, so what it collects is held by that server's operator (opendesk Cloud, or the person's own organization), not by a third party. The one third party in the path is Google's Firebase Cloud Messaging, which delivers a push; it is declared below.

## Data collected

| data type | collected | shared | purpose | optional | source |
| --- | --- | --- | --- | --- | --- |
| Email address | yes | no | account management, app functionality | no (it is the account) | `app/src/main/kotlin/de/swovo/opendesk/core/session/SessionStore.kt` |
| Name | yes | no | account management, app functionality | no | `app/src/main/kotlin/de/swovo/opendesk/core/session/SessionStore.kt` |
| User IDs | yes | no | account management, app functionality | no | `app/src/main/kotlin/de/swovo/opendesk/core/session/DeviceAccount.kt` |
| Emails and other messages (tickets, replies, notes, chat) | yes | no | app functionality | no (it is the product) | `app/src/main/kotlin/de/swovo/opendesk/core/stores/TicketStore.kt` |
| Files and docs (attachments the person adds) | yes | no | app functionality | yes | `app/src/main/kotlin/de/swovo/opendesk/core/files/` |
| Photos (a profile photo, a workspace logo or a brand's logo or icon the person picks and uploads; a brand picture is a workspace image an admin picks, it is bounded, written again so no location or camera data goes with it, sent to the server and not kept on the phone beyond the request, `ImageUploadTest`) | yes | no | account management, app functionality | yes | `app/src/main/kotlin/de/swovo/opendesk/app/SettingsSection.kt`, `app/src/main/kotlin/de/swovo/opendesk/core/images/ImageUpload.kt` |
| Device or other IDs (the push registration token) | yes | yes, with Google as the push service provider | app functionality (notifications) | yes (push can be off) | `app/src/main/kotlin/de/swovo/opendesk/core/push/PushManager.kt` |
| Device or other IDs (the browser signals Cloudflare Turnstile reads for the human check, shown in a web view on sign-in, sign-up and password reset only when the server turns the check on) | yes | yes, with Cloudflare as the security provider | fraud prevention, security and compliance | no (the server decides) | `app/src/main/kotlin/de/swovo/opendesk/ui/turnstile/Turnstile.kt` |

## Data not collected

Location, contacts, calendar, photos and videos the person did not pick to upload, audio, health and fitness, financial information (billing opens the web, the app never takes a card), biometric information (a passkey uses the system's own sheet; the app receives only the signed passkey assertion, `app/src/main/kotlin/de/swovo/opendesk/core/session/Passkeys.kt`), web browsing history, installed apps, search history outside the helpdesk's own search, app interactions for analytics, crash logs and diagnostics. The app has no analytics and no crash reporter: `app/src/test/kotlin/de/swovo/opendesk/ReleasePolicyTest.kt` and `SourceInvariantsTest.kt` hold that (Firebase Analytics collection is off in the manifest).

## Security practices

| question | answer | source |
| --- | --- | --- |
| Is data encrypted in transit? | Yes: HTTPS only, no cleartext, system certificate authorities only. | `app/src/main/res/xml/network_security_config.xml` |
| Can people ask for their data to be deleted? | Yes: "Delete account" in the app removes the account and its data on the server; owners can delete a workspace. | `app/src/main/kotlin/de/swovo/opendesk/core/stores/AccountStore.kt` |
| Data stored on the phone | Sign-in tokens sealed with an Android Keystore key and unsent drafts sealed; nothing else of the workspace except the attachments the person opens, which are saved unencrypted in the app's private cache folder (not readable by other apps, removed when the account is removed or signed out, and by Android when it needs the space); all of it excluded from backup and device transfer. | `app/src/main/res/xml/data_extraction_rules.xml` |
| Where opened attachments are kept | The app's private cache folder, under one folder per attachment; opened or shared only through the app's own file provider. | `app/src/main/kotlin/de/swovo/opendesk/core/files/AttachmentFiles.kt` |
| Independent security review | Not claimed. | none |

## Notes for the maintainer

- Firebase Cloud Messaging receives the registration token and the push's identifiers (never ticket text). Google's form treats a service provider that processes data on the developer's behalf as not "sharing"; the row above says "yes" to be conservative. Decide in the Play Console.
- Cloudflare Turnstile runs in a web view and sets its own cookie there. Google treats a security provider that works on the developer's behalf as not "sharing"; the row says "yes" to be conservative. It appears only when the server has a Turnstile site key. Decide in the Play Console.
- A self-hosted instance's operator is the controller of what that server holds; the privacy policy pointer is in `privacy-policy.md`.
