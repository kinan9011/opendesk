# Publishing opendesk on Google Play

A click path for the Play Console. The copy and answers are in the files beside this one; each step
says which. The App Store twin is `ios/appstore/README.md`.

| file | what it holds |
| --- | --- |
| `listing-en-US.md` | title, short and full description |
| `data-safety.md` | the Data safety form, row by row, with the file that backs each answer |
| `content-rating.md` | the IARC questionnaire |
| `review-notes.md` | what Play review needs to get in |
| `permissions.md` | the permissions and why |
| `screenshots.md` | sizes and the shot list |
| `release-notes-template.md` | what's new |
| `privacy-policy.md` | the policy address |

## Before you start

1. **A developer account.** Pay the one-time registration fee and verify your identity. Create it as
   an **organization** (it needs a D-U-N-S number): the account name and address are shown on the
   store page, so use the company that operates opendesk Cloud, the one named on
   `https://opendesk.sh/terms`. A **personal** account created recently must first run a closed
   test with at least 12 testers for 14 days before it can publish to production (Play shows the
   current numbers on the Dashboard). Organization accounts are exempt.
2. **The privacy policy** at `https://opendesk.sh/privacy` has to describe the mobile apps (the
   Android app, Firebase Cloud Messaging for push, Cloudflare Turnstile for the human check) before
   you submit. It is a legal text: have it reviewed, then publish it. The Data safety form in
   `data-safety.md` must say the same.
3. **A real reviewer login** if you want Play review to see more than the demo. The demo needs
   no account, but it hides Spaces, Ollie and Collab mail. See `review-notes.md`.
4. **An upload key.** `task android:keystore` (from the repository root) creates the upload keystore
   and `android/signing.env`, and asks for a password. Back up the keystore and its passwords. A lost
   upload key can be reset through Play support, but it takes days. `task android:signing:fingerprint`
   prints its SHA-256 for step 4 below.
5. **Firebase for push.** Create the Firebase project and set the `FCM_*` variables as in
   `android/README.md` (Release runbook, step 4).

## Steps in the Play Console

### 1. Create the app

All apps, Create app.

| field | value |
| --- | --- |
| App name | `opendesk: shared inbox` |
| Default language | English (United States) |
| App or game | App |
| Free or paid | **Free**. A free app can never become paid. |
| Declarations | tick the Developer Program Policies and US export laws boxes |

The package name `de.swovo.opendesk` is fixed by the first bundle you upload.

### 2. Set up your app (Dashboard)

Work down the task list. Each row says what to choose.

| task | answer |
| --- | --- |
| Privacy policy | `https://opendesk.sh/privacy` |
| App access | **All or some functionality is restricted.** Add one set of instructions. Name: "Demo and Cloud account". Instructions: paste the text of `review-notes.md`, with the reviewer account's email and password. |
| Ads | **No**, the app contains no ads |
| Content rating | Start questionnaire. Category: **Utility, productivity, communication or other**. Answers in `content-rating.md`. |
| Target audience and content | Target age group: **18 and over** only. This keeps the app out of the Families policy. The terms set a minimum age of 16. "Does your app appeal to children?" **No**. |
| Data safety | answers from `data-safety.md` (below) |
| Government apps | **No** |
| Financial features | **My app doesn't provide any financial features** |
| Health | **No** health features |
| Advertising ID | **No**. The app does not use the advertising ID, and Firebase's ad ID collection is off in the manifest. |
| News apps | **No**, it is not a news app |

#### Data safety

| question | answer |
| --- | --- |
| Does your app collect or share any of the required user data types? | **Yes** |
| Is all of the user data collected by your app encrypted in transit? | **Yes**, HTTPS only |
| Do you provide a way for users to request that their data is deleted? | **Yes**. In the app: Settings, Security, Delete account. Web link for requests: `https://opendesk.sh/privacy#deletion` |
| Data types | tick the types in the "Data collected" table of `data-safety.md`: Name, Email address, User IDs, Emails and other messages (in the form: **Emails** and **Other in-app messages**), Files and docs, Photos, Device or other IDs. For each: collected **Yes**; shared as the table says; purpose and optional as the table says; "Collected" not "processed ephemerally" except where the table says so. |
| Independent security review | **No** |

After the form, Play shows a preview of the label. Compare it with `data-safety.md` row by row before
you submit.

### 3. Store listing (Grow, Store presence, Main store listing)

| field | value |
| --- | --- |
| App name | from `listing-en-US.md`, Title |
| Short description | from `listing-en-US.md`, Short description (80 at most) |
| Full description | from `listing-en-US.md`, Full description (4000 at most) |
| App icon | 512 x 512 PNG, 32 bit, 1 MB at most: `brand/icons/icon-512.png` |
| Feature graphic | 1024 x 500 PNG or JPEG, no transparency |
| Phone screenshots | 2 to 8, from `screenshots.md` |
| 7 inch and 10 inch tablet screenshots | recommended: the app has tablet layouts |

Store settings (Grow, Store presence, Store settings):

| field | value |
| --- | --- |
| App category | **Business** |
| Tags | up to five that Play offers, such as "Help desk" or "Productivity" |
| Email address | `team@opendesk.sh` (public) |
| Website | `https://opendesk.sh` |
| Phone number | optional |
| External marketing | off until you want Google to promote the app |

### 4. App signing (after the first upload in step 5)

Test and release, Setup, App signing: **Use Play App Signing** (it is the default for new apps).
Upload the first bundle signed with your upload key. Afterwards copy two SHA-256 fingerprints, the
**upload key certificate** and the **app signing key certificate**, into the repository variable
`ANDROID_APP_FINGERPRINTS` (comma separated) with `ANDROID_APP_PACKAGE` set to `de.swovo.opendesk`, so
`https://app.opendesk.sh/.well-known/assetlinks.json` is written. Without it links to
`app.opendesk.sh` open in the browser and passkeys cannot bind to the app.

### 5. The first bundle, by hand

The API cannot create the first release (`android/README.md`). From the repository root:

```sh
task android:release VERSION_CODE=1 VERSION_NAME=0.5.0
```

(see `android/Taskfile.yml` for the exact arguments; it builds the APK and the bundle, then runs
`android/scripts/check-release.sh`). In the Console: Test and release, Testing, **Internal testing**,
Create new release, upload `app-release.aab`, add release notes from `release-notes-template.md`, add
yourself and teammates as testers (an email list), Save, Review release, Start rollout. Install from
the opt-in link on a real phone and check sign-in, a ticket, a push and Delete account.

### 6. Production

Test and release, Production, Create new release. Choose the bundle from the library (or upload the
next one). Release notes: 500 characters at most, in `<en-US>` tags. Countries: Production, Countries
/ regions, add all. Roll out to a percentage first (20 percent is a good start) and raise it once
crash and ANR rates look quiet in Android vitals.

Turn on **Managed publishing** (Publishing overview) if you want to choose the moment an approved
update goes live.

From then on CI can publish: a `v*` tag uploads the signed bundle, a plain version such as `v1.2.3` to
**production** and a prerelease such as `v1.2.3-beta.1` to the `beta` (open testing) track
(`.github/workflows/android.yml`). It needs `PLAY_SERVICE_ACCOUNT_JSON`: create a service account in
the Google Cloud project that is linked to the Console (Setup, API access), then Users and
permissions, invite its email, give it release rights for this app only. A tag with no extra care
reaches production straight away, so do the first release by hand as in step 5 and 6, and keep a
prerelease tag for anything you want to test publicly first.

### 7. Send for review

Publishing overview, Send changes for review. The first review can take several days. Play tells you
by email when it is live or what it wants changed.

## Policy declarations people forget

| item | answer |
| --- | --- |
| Foreground services | none, so no declaration form |
| Exact alarms, full screen intents, all files access, accessibility service | not used |
| Photo and video permissions | not used; pickers only |
| Target API level | the app targets 36; Play asks for the latest or one below |
| 16 KB page size | the app has no native code of its own; check the bundle explorer warns of nothing |
| Sensitive permissions (SMS, call log, location) | none requested |
| Account deletion | in the app (Settings, Security, Delete account) and on the web (`https://opendesk.sh/privacy#deletion`) |

## After the first release

1. Watch Android vitals (crashes and ANRs) and Pre-launch report for a week.
2. Keep `data-safety.md` and the Console form together: when the app starts collecting something new,
   change both before shipping it.
3. Check `https://app.opendesk.sh/.well-known/assetlinks.json` returns the fingerprints.
