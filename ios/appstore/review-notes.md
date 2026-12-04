# Notes for App Review

Paste the text under "Notes" into App Store Connect, version page, App Review Information, Notes.
Fill the other fields from the table. The release build has no demo mode, so App Review needs a real
account: create it on opendesk Cloud before you submit and keep it working while the app is in review.

## Fields

| field | value |
| --- | --- |
| Sign-in required | Yes |
| User name | the reviewer account's email, an address you control |
| Password | a long random password made for this account only |
| First name, last name | a person who can answer review questions |
| Phone number | a number that is answered during review hours |
| Email | `team@opendesk.sh`, or a monitored address |
| Attachment | optional: a short screen recording of the inbox, a ticket reply and Delete account |

## Preparing the reviewer account

1. Sign up on `https://app.opendesk.sh` with the reviewer email. Do not turn on two-factor sign-in for
   this account: App Review cannot receive a code.
2. Create a workspace, for example "App Review". Make the account its owner.
3. Fill it so every tab has something to look at: three or four tickets with replies and an
   attachment, a contact and a company, a help center article, a wiki page, one saved reply.
4. Connect a mailbox only if you want review to see inbound mail; a test mailbox is enough.
5. Turn Ollie on for the workspace if you want review to see the assistant (it needs the instance's
   AI provider to be configured).
6. Sign in once on the real TestFlight build, so you know the account works before Apple tries it.

Apple may test Delete account on the reviewer account. If a review comes back saying the sign-in
failed, check that the account still exists and sign it up again with the same email and password.

## Notes

opendesk is a helpdesk: a shared team inbox, live chat, a help center and an internal wiki. This app
is the iPhone client of an opendesk server. The server is opendesk Cloud by default; a company can
also run its own server and choose it on the sign-in screen ("Self-hosted").

To review, sign in with the account in the fields above (email and password). The workspace "App
Review" has sample tickets, contacts, a help center and a wiki. Sign in with Apple, Google,
Microsoft, GitHub and a passkey are offered too. Sign in with Apple creates or opens an account on
the same server.

Account deletion: Account tab, scroll to the bottom, "Delete account". An account that signed in with
Apple, Google or a passkey has no password: leave the password field empty and the app asks for a
fresh sign-in if the last one is older than 12 hours. Deleting the reviewer account ends it; the
account can be created again with the same email.

Payments: the app contains no in-app purchase, no price, and no link or button to buy or change a
plan. opendesk Cloud is a business service that organizations buy from our website; the app is a
free client for people who already use a workspace, like other helpdesk clients. The "Plan and
billing" screen only shows the current plan and limits, read only.

User-generated content: messages and notes are private to one workspace, shared only among its
members and the customers who write to that workspace through its email address or chat widget.
There is no public feed and no way to search or contact people across workspaces. Agents can mark a
ticket as spam, delete it, and workspace admins can remove members. Reports of abuse reach us at
`team@opendesk.sh`.

Permissions: the app asks for notifications only, when the person turns them on. It reads no
contacts, location, camera or microphone. Photos and files are chosen in the system pickers.

Data: no analytics, no tracking, no ads, no third party SDKs. The app talks only to the opendesk
server the person chose, over HTTPS.

Encryption: the app uses only HTTPS and Apple's own cryptography (`ITSAppUsesNonExemptEncryption` is
false).

Ollie, the assistant, is run by the server. Every change it proposes needs the person's approval in
the app before it runs.
