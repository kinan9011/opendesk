# Screenshot shot list

I could not take screenshots in this environment (no Mac, no simulator). This list says what to
capture. The release build has no demo, so shoot from the reviewer account (`review-notes.md`) on a
real workspace with made-up data, or run a Debug build in the simulator, where "Explore the demo"
opens the same made-up workspace on every run.

## Sizes

App Store Connect needs one set at the largest size it asks for; Apple scales it for smaller
phones. Use PNG or JPEG, no alpha, no device frame needed.

| device | size (portrait) | needed |
| --- | --- | --- |
| iPhone 6.9 inch (iPhone 16 and 17 Pro Max class) | 1320 x 2868 | yes, 1 to 10 shots |
| iPad 13 inch (iPad Pro M4 and later) | 2064 x 2752 | only if the app ships on iPad, 1 to 10 shots |

A simulator at those device sizes gives the exact pixels: `xcrun simctl io booted screenshot file.png`.

## Shots

Take these in order; the first three show on the search results, so they carry the story.

| # | screen | how to reach it | iPhone | iPad | theme |
| --- | --- | --- | --- | --- | --- |
| 1 | The shared inbox | Inbox, "My tickets" | yes | yes (list beside ticket) | light |
| 2 | A ticket with its thread and the reply bar | open any ticket with two replies | yes | yes | light |
| 3 | Ollie summarizing a ticket | open a ticket, Ollie | yes | no | light |
| 4 | Notifications with a push action | Notifications tab | yes | no | dark |
| 5 | Contacts and one contact's tickets | Contacts, open a contact | yes | yes | light |
| 6 | Reports | Reports | yes | yes | light |
| 7 | The sign-in screen with Sign in with Apple | sign out, show the server's options | yes | no | dark |

Captions are optional. If you add them keep them plain: "Work the shared inbox", "Answer in one
place", "Ask Ollie", "Never miss a customer", "Know your customers", "See how the team is doing".

## Rules that get a screenshot rejected

- Show the app in use, not a splash or a login form alone (shot 7 is one of seven, not the first).
- No other platform's hardware or marks, no prices, no mention of other stores.
- Use made-up names and addresses. No real customers.
- One set per size; the iPad set must be iPad screens, not stretched iPhone shots.
