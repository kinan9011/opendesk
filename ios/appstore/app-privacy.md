# App Privacy answers

These are the answers for App Store Connect, App Privacy. They match the app's privacy manifest
(`ios/Opendesk/PrivacyInfo.xcprivacy`): change one, change the other.

The app talks only to the opendesk server the person chose, so what it collects is held by that
server's operator (opendesk Cloud, or the person's own organization). There is no third party SDK in
the app, no analytics and no crash reporter. The one outside service in the path is Apple's push
service (APNs), which delivers a notification.

## Top level

| question | answer |
| --- | --- |
| Do you or your third-party partners collect data from this app? | **Yes, we collect data.** The app sends what the person types and uploads to their opendesk server. |
| Do you use data for tracking? | **No.** Every type below is "not used to track you". |

## Data types

For each type: **Linked to the user: Yes. Used for tracking: No. Purpose: App Functionality** (and only that).

| category | type | what it is in the app | optional |
| --- | --- | --- | --- |
| Contact Info | Name | the person's name on their account; names of contacts and teammates the workspace holds | no |
| Contact Info | Email Address | the account's sign-in address; contacts' addresses | no |
| Contact Info | Phone Number | the phone number on a person's workspace profile that customers see; a contact's phone number an agent reads or edits | yes |
| User Content | Emails or Text Messages | tickets, replies, notes, live chat, mail in Collab | no, it is the product |
| User Content | Photos or Videos | a profile photo, a logo or a picture the person picks in the system photo picker and attaches or uploads | yes |
| User Content | Customer Support | tickets, replies and chat with the workspace's customers | no |
| User Content | Other User Content | wiki pages, help center articles, saved replies, files and settings the person writes | no |
| Identifiers | User ID | the account's id on the server | no |
| Identifiers | Device ID | the push notification token and device name that register this phone for notifications | yes (notifications can be off) |

## Types to answer "not collected"

Health and Fitness, Financial Info (billing is web only; the app never takes a card), Location
(coarse or precise), Sensitive Info, Contacts (the phone's address book is never read), Browsing
History, Search History (the search box queries the helpdesk, which is user content), Purchases,
Usage Data (no analytics, no product interaction, no advertising data), Diagnostics (no crash data,
no performance data), Audio Data, Gameplay Content, Other Data.

## Things people ask

| question | answer |
| --- | --- |
| Does the app read the camera, microphone, location, contacts or photo library? | No permission is requested. Photos and files are chosen in the system pickers, which give the app only what the person picks. |
| What is the local network string for? | `NSLocalNetworkUsageDescription`: connecting to a development or self-hosted server on the person's own network. |
| Is data encrypted in transit? | Yes. HTTPS only. The `NSAllowsLocalNetworking` exception is for servers on the local network. |
| Can people delete their data? | Yes. Account tab, Delete account removes the account and its data on the server; an owner can delete a workspace. |
| Does Sign in with Apple share anything extra? | Apple shares the name and email the person allows (it may be Apple's private relay address). Only the identity token and, once, the name are sent to the server. |
| Do you share data with third parties? | Not as the App Store defines it. Apple's push service gets a device token and a notification identifier, never ticket text. |
