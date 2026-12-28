---
id: 01MAYT6Z08C3N0N67N2HEWCJFV
title: Mail composer locks Send on its own save
status: backlog
ready: false
creator: Kinan
goal: "The Collab mail composer never reports its own save as somebody else's change, and a real change by a teammate or another device still stops it."
context: |-
  Came in with upstream 3aeb5d4d (#904, draft version check), merged by WAFFCX. Three cases still show 'This draft changed or was removed' and lock Send and autosave; only 'Discard my edits' is offered:
  1. Undo send is 0, Send with unsaved edits, the mail provider refuses: the server stored a new draft_version, the composer keeps the old one.
  2. An autosave is stored but its answer is lost on the network.
  3. A reply is closed within 2 s of typing and opened again.
  Files: web/src/components/collab/MailComposer.tsx, internal/collab/api_drafts.go.
  Dead ends, see the bughunt notes on WAFFCX: trusting sent_by (overwrites the member's own save from another device) and comparing content (the server rewrites links, orders files by upload end). Attempts are on local branch waffcx-composer-attempts, do not merge them.
  Likely fix: a write id the client sends and the server stores with the draft. Needs a column, a migration and an API parameter.
  Check first whether upstream has fixed it.
definition-of-done: "All three cases let the member correct and send again, each covered by a test"
tags: []
blocked-by: []
related: []
follows: 01MAYKFDEDMM7KNQ4HB4WAFFCX
commits: []
created-at: 2026-12-28T17:12:17Z
updated-at: 2026-12-28T21:23:44Z
updated-by: Kinan
---

# Mail composer locks Send on its own save

## Definition of Done

- [ ] All three cases let the member correct and send again, each covered by a test
- [ ] A save by a teammate, another device or an AI key still shows the conflict and is not overwritten, covered by a test
- [ ] contracts/collab.md and contracts/api.md describe the rule

## Options

- [ ] brainstorm
- [ ] planning

## Plan

<Steps, in order — filled in by the pre-process step, or by you.>

## Progress
- **2026-12-28 17:20 · Kinan** — Older composer faults, on origin/main 6a909f3c too, not from the merge (scratch tests of WAFFCX): 1) text typed while Send's own save or request runs is not in the sent mail; the subject and recipient fields stay editable then, only the body is read-only. 2) A draft discarded while Send's own save runs is sent all the same, with Undo send on: sendNow in web/src/components/collab/MailComposer.tsx does not look at gone after its await saveNow().
- **2026-12-28 17:23 · Kinan** — Correction: fault 2 of the note before (a draft discarded while Send's own save runs is sent) is fixed in WAFFCX with a test. Fault 1 stays here.
- **2026-12-28 17:39 · Kinan** — From the hunt on WAFFCX at 9f3b7d1e, MailComposer.tsx: 1) older, on origin/main 6a909f3c too: a file added while Send waits for a save is not in the sent mail, uploads are only checked before the wait. 2) edge from upstream 3aeb5d4d, reproduced by the hunt: From account switched while a save runs; the old draft's removal carries an outdated version and is refused, and the composer stays on the old account's draft.
- **2026-12-28 17:51 · Kinan** — From the hunt on WAFFCX at 332c0b89, web/src/components/collab/MailComposer.tsx:348 (setKeptFiles in saveNow), older, on origin/main 6a909f3c and a248f902 too: a file removed while a save runs comes back when that save answers, because the answer replaces the file list with everything the save stored. 1) The save answers before the 2 s pause ends: the file chip reappears and the next save keeps the file in the draft. 2) Undo send 0, the file is removed while Send waits for a running save: the file is sent. Reproduced on all four versions tested (origin/main, a248f902, 9f3b7d1e, 332c0b89): ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt7/head/web/src/components/collab/Probe.test.tsx, cases R2b and R4 undo 0. The variants that are new at 332c0b89 are a blocker on WAFFCX; one fix that leaves out files removed since the save started may cover both.
- **2026-12-28 18:14 · Kinan** — Two composer faults with files, MailComposer.tsx saveNow, both on origin/main 6a909f3c too. 1) Kept files are named by their place in the stored draft; a queued save or Send that starts in the moment another save ends still uses the old places: with files a and b, remove a, press Send or type on while that save runs, and b is gone (cases P1, P2, P6 of hunt 6). 2) A file removed while a save runs comes back as a chip when the save ends and the next save keeps it (R2b, and R4 with Undo send off, of hunt 7). Setting latest.current from the save's answer alone (332c0b89, removed again in fc69255e) fixes 1 and breaks more: files removed since the save began were mailed in R1 to R4. A correction that also leaves out what was removed meanwhile passes all of these in a scratch copy: ~/ai-tmp/claude-1000/s/122852223774/scratchpad/files-left.patch, applies on 332c0b89.
- **2026-12-28 18:29 · Kinan** — Fixed in WAFFCX, no longer part of this ticket: both faults of the note about files in saveNow (a kept file lost after another was removed; a removed file coming back when a save ends), with tests. Still here: text typed or a file added while Send waits for a save is not in the mail, and the From account switched while a save runs.
- **2026-12-28 18:40 · Kinan** — From the hunt on WAFFCX at aa7ce5d7, web/src/components/collab/MailComposer.tsx, older, on origin/main 6a909f3c and a248f902 too, both reproduced: 1) Undo send on, a kept or new file is removed while Send's own save runs: the file is sent. sendNow (:624-628) holds what that save stored and does not look at what changed since; the file chips stay clickable then (cases W1, W2). 2) A forward's first save runs with the original's files and 'Forward attachments' is switched off: the files come back as chips when it answers and the next save keeps them (case F3). With Send pressed as well this is new in WAFFCX and noted there as a blocker. Tests: ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt8/head/web/src/components/collab/Probe8.test.tsx (copies of HEAD, origin/main 6a909f3c, a248f902, 9f3b7d1e; logs ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt8/*.log)
- **2026-12-28 19:00 · Kinan** — Files, still here after WAFFCX, all on origin/main too: a file still uploading when Send stops waiting is not in the mail (P4); a file removed while Send's own save runs, Undo send on, is still sent (W1, W2); forwarded files switched on while the first save runs are not added, because saving a draft again has no field for them; the From account switched while a save runs. Fixed in WAFFCX: forwarded files switched off while a save runs coming back in the draft.
- **2026-12-28 19:10 · Kinan** — From the hunt on WAFFCX at d00a8eac, web/src/components/collab/MailComposer.tsx, both reproduced, not blockers there. 1) Switching the From account drops every file the draft already holds (the effect at :459-475 calls setKeptFiles([])): the chips go and the mail is sent without them, also after switching back to the first account. Same on origin/main 6a909f3c, a248f902 and aa7ce5d7 (cases A2, Z1). Switched away and back while a save runs (A1): origin/main sends the files, a248f902 shows them but locks Send with the conflict, WAFFCX since aa7ce5d7 sends without them, as without a running save. 2) A draft from another mail program whose text shows a file stored as an attachment (logo.png before report.pdf): report.pdf removed while the first save runs comes back and is sent, on all four versions (C2). Tests: ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt9/head/web/src/components/collab/Probe9.test.tsx (same file in main, a24, aa7 beside it; logs ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt9/*.log)
- **2026-12-28 19:37 · Kinan** — Reply left while an upload is still in progress, or after one failed: that file is not remembered with the reply, on origin/main too. (Finished uploads are, since WAFFCX.)
- **2026-12-28 19:53 · Kinan** — From the hunt on WAFFCX at cfda3bd8, web/src/components/collab/MailComposer.tsx, not blockers there. 1) Forward attachments switched off is not remembered with an inline forward (:221 always starts on): forward a mail with secret.pdf, type, switch off, leave within 2 s, come back, press Forward: the switch is on again and Send mails secret.pdf, Undo send 0 and 5 s. Same on origin/main 6a909f3c, a248f902 and 0c229989; reproduced (F10). 2) A composer left or closed while a file still uploads never saves its text: saveNow (:343) waits 2 s again and again, because the closed composer never sees the upload end. A new mail in the floating composer is lost with it, a reply is kept in memory only. Same on all four versions; reproduced (N4). 3) Reply pressed again for the same kind of reply while it is open (the r menu item of a message): the new composer reads the remembered reply before the old one has written its uploads, so a finished upload no save has stored (the save failed) has no chip and is not mailed. Same on all four versions; reproduced with a new key on the composer, not through ThreadView (N3). 4) More of the case logo.png and report.pdf: a new upload removed while the first save of such a draft runs comes back too and is mailed. Same on all four versions; reproduced (N6). 5) Only read: an upload remembered with a reply for more than 24 hours is purged by the server (internal/helpdesk/tickets/periodic.go:270), then saves and Send are refused until its chip is removed; before cfda3bd8 the file was missing without a word. Tests: ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt10/head/web/src/components/collab/Probe10.test.tsx (same file in main, a24, c0 beside it; logs ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt10/logs)
- **2026-12-28 20:09 · Kinan** — Accepted known limit of WAFFCX: a reply kept open in memory remembers its finished uploads; the server purges uploads no message holds after 24 hours (internal/helpdesk/tickets/periodic.go), so after that saving and Send are refused until the file's chip is removed. An error is shown, nothing is sent wrongly.
- **2026-12-28 20:45 · Kinan** — From the hunt on WAFFCX at 497de5da, web/src/components/collab/MailComposer.tsx, remove button of a stored file (:966), not a blocker there: stored files are named by their place, so a click on remove between a save's answer and the next render (a few milliseconds) uses an old place. Stored draft with a, b, c: remove a, click remove on b just as that save answers. origin/main 6a909f3c, a248f902, 0c229989, cfda3bd8 and 1ddfdfbb drop c and mail b; 497de5da shows c but mails neither. Undo send 0 and 5 s, reproduced with a click placed in that gap: ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt12/head/web/src/components/collab/Probe12.test.tsx, case S2 (same file in the other copies beside it; logs ~/ai-tmp/claude-1000/s/122852223774/scratchpad/hunt12/logs)
- **2026-12-28 21:23 · Kinan** — Seen while comparing versions for WAFFCX, on origin/main too: a file attached to an otherwise untouched reply is gone when the reply is left within 2 s and opened again; it is not shown and not sent.
