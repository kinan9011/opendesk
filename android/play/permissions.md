# Permissions

The app asks for two permissions. Nothing else is declared, and the release check (`android/scripts/check-release.sh`) fails if the built manifest holds another one.

| permission | what it is for | when it is used |
| --- | --- | --- |
| `android.permission.INTERNET` | Talking to the opendesk server the person chose (Cloud or their own), over HTTPS only. | Every request. Nothing is sent in the demo. |
| `android.permission.POST_NOTIFICATIONS` | Showing a ticket alert (a new ticket, a reply, an assignment) that the person turned on. | Asked once, when the person turns notifications on (Android 13 and up). The app works without it. |

The passkey library (Credential Manager) adds `android.permission.USE_BIOMETRIC` and `android.permission.USE_FINGERPRINT`: the system's own passkey sheet may ask for a fingerprint or face. The app's code never asks for either and holds no biometric key of its own; they are merged in by the library and are listed so the release check knows them.

The Firebase Messaging library adds the permissions it needs to receive a push (network state, wake lock and its own receiver permission). They are merged in by the library, are not declared by the app, and are listed here so the release check knows them: `android.permission.ACCESS_NETWORK_STATE`, `android.permission.WAKE_LOCK`, `com.google.android.c2dm.permission.RECEIVE` and `de.swovo.opendesk.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.

Not requested, on purpose: contacts, location, camera, microphone, phone, SMS, storage (files are picked with the system picker and saved with the system's own dialog), and running at boot.
