# Publishing opendesk on the App Store

A field by field guide for App Store Connect. Copy and answers live beside this file, so each step
says which file to paste from.

| file | what it holds |
| --- | --- |
| `listing-en-US.md` | name, subtitle, promotional text, description, keywords, URLs, what's new |
| `app-privacy.md` | every App Privacy question with its answer |
| `age-rating.md` | the age rating questionnaire |
| `review-notes.md` | the App Review information, ready to paste |
| `screenshots.md` | sizes and the shot list |

The Google Play twin is `android/play/README.md`.

## Before you start

1. **Apple Developer Program, as an organization.** The enrolled legal entity is the seller shown on
   the store page and in the EU's trader details, so enroll as the company that operates opendesk
   Cloud (the one named on `https://opendesk.sh/terms`). Organizations need a D-U-N-S number; Apple
   verifies it, which can take days. Do this first.
2. **Identifier.** In Certificates, Identifiers & Profiles, the App ID `de.swovo.opendesk` needs
   these capabilities: Push Notifications, Associated Domains and **Sign in with Apple** (tick
   "Enable as a primary App ID"). App Attest needs no switch; the entitlement is in the app.
3. **Repository settings** for the upload: variable `IOS_TEAM_ID`, secrets `APPLE_API_KEY`,
   `APPLE_API_KEY_ID`, `APPLE_API_ISSUER` (`ios/README.md`).
4. **The server side** of what the app uses is in `deploy/README.md` (APNs key, `app_attest_app_ids`,
   Sign in with Apple, `APPLE_APP_IDS` for associated domains). On the Cloud `apple_signin_client_ids`
   defaults to `de.swovo.opendesk`.
5. **A reviewer account** on opendesk Cloud: see `review-notes.md`. The release build has no demo, so
   App Review cannot get in without one.
6. **The privacy policy** at `https://opendesk.sh/privacy` has to describe the mobile apps (the
   iPhone app, Apple push, App Attest) before you submit. It is a legal text: have it reviewed, then
   publish it. The App Privacy answers in `app-privacy.md` must say the same thing.

## Decisions to make first

| decision | recommendation |
| --- | --- |
| iPad | The project targets iPhone and iPad (`TARGETED_DEVICE_FAMILY = "1,2"`). Keep it and take the iPad screenshots, or set it to `1` for an iPhone only first release. Do not ship iPad without looking at it on an iPad. |
| Minimum iOS | The project's deployment target is iOS 26.0, so only phones on iOS 26 or later see the app. That is a product choice; lower it before submitting if you want older phones. |
| Countries | All countries. In the EU you must also fill in trader status (step 8). |
| Price | Free. There are no in-app purchases; billing is web only and read only inside the app. |

## What the build already does for review

- Sign in with Apple is offered first, beside Google, Microsoft and GitHub (guideline 4.8).
- Delete account is in the Account tab and works for accounts without a password (guideline 5.1.1(v)).
- Nothing in the app opens a page to buy or change a plan (guideline 3.1.1). The plan and billing
  screen is read only.
- Export compliance is answered by the build: `ITSAppUsesNonExemptEncryption` is `false` (the app
  uses only HTTPS and Apple's own crypto).
- No tracking and no third party SDKs: the privacy manifest (`ios/Opendesk/PrivacyInfo.xcprivacy`)
  says so and lists the data in `app-privacy.md`.

## Steps in App Store Connect

### 1. Create the app

My Apps, **+**, New App.

| field | value |
| --- | --- |
| Platforms | iOS |
| Name | `opendesk: shared inbox` |
| Primary language | English (U.S.) |
| Bundle ID | `de.swovo.opendesk` (pick it from the list) |
| SKU | `opendesk-ios` |
| User access | Full access |

### 2. Upload a build

The iOS workflow uploads from a version tag (`ios/README.md`). The same tag also starts the server
and desktop release, so for the first build push a prerelease tag such as `v0.5.0-beta.1` and read
`.github/workflows/release.yml` first to see what it does. The marketing version is the tag's
numeric part (`0.5.0`) and the build number is the workflow run number and attempt.

On a Mac you can instead open `ios/Opendesk.xcodeproj`, Product, Archive, Distribute App, App Store
Connect, Upload. Either way the build shows in TestFlight after Apple processes it (about 15
minutes). Answer "Missing compliance" with nothing: the build already declares it.

### 3. TestFlight first

Test the real build before review. Sign in with Apple does not work in the simulator for production
identity, so test it on a phone.

1. TestFlight, Internal Testing, add a group, add yourself and teammates (they need App Store
   Connect users). No review needed.
2. Check: sign in with email, with Sign in with Apple, with a passkey; open a ticket; receive a push;
   delete a test account that signed in with Apple.
3. External testing (people outside the team) needs Beta App Review. Test information: the reviewer
   account from `review-notes.md`, your feedback email.

### 4. App information

| field | value |
| --- | --- |
| Subtitle | from `listing-en-US.md` |
| Category | Primary: Business. Secondary: Productivity |
| Content rights | "Does your app contain, show, or access third-party content?" **No.** What the app shows is the signed-in workspace's own data. |
| Age rating | open the questionnaire, answers in `age-rating.md` |
| License agreement | Apple's standard EULA. The terms at `https://opendesk.sh/terms` are the service terms; add the link to the description too. |

### 5. Pricing and availability

Price: Free (USD 0). Availability: all countries and regions. Pre-orders: off. Distribution: public
on the App Store.

### 6. App privacy

Privacy policy URL: `https://opendesk.sh/privacy`. Then App Privacy, Get Started: answer from
`app-privacy.md` row by row. Publish it after you check it against the privacy policy.

### 7. The version page (1.0 Prepare for Submission)

Paste from `listing-en-US.md`: promotional text, description, keywords, support URL, marketing URL,
copyright, what's new. Upload the screenshots from `screenshots.md`. Under Build, choose the
processed build. Leave "Sign-in required" on and fill the App Review block from `review-notes.md`.

Version release: choose **Manually release this version**, so you control the day. After the first
version, "Release update over 7 days with phased release" is the safe choice.

### 8. EU trader status (Business, Compliance)

Apple asks every app that is sold in the EU whether you are a trader. A company that sells a paid
service (opendesk Cloud plans) is a trader: answer **Yes**, and enter the company's address, phone
number and email. Apple shows them on the store page in the EU. Use a real, monitored phone number
and `team@opendesk.sh`; Apple verifies them.

### 9. Submit

Add for Review, then Submit. Review usually takes one to two days. If it is rejected, answer in
Resolution Center; the notes you pasted already explain the decisions below.

## Answers you will be asked again

| question | answer |
| --- | --- |
| Does the app use the Advertising Identifier (IDFA)? | No |
| Does the app use encryption? | Yes, and it is exempt (HTTPS only). The build declares it. |
| Is the app for kids? | No |
| Does the app have user-generated content? | Yes, private to a workspace. See `review-notes.md` for how it is handled. |
| Does it let people buy anything? | No. No in-app purchase, no external link to buy. |
| Demo account required? | Yes, see `review-notes.md` |

## After approval

1. Release the version (or let phased release run).
2. Keep `v*` tags flowing: each tag uploads a new build to TestFlight. Pick it on the next version
   page and submit; the fields above stay.
3. Check the first push from production, and `https://app.opendesk.sh/.well-known/apple-app-site-association`.
