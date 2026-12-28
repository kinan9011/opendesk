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
updated-at: 2026-12-28T17:39:55Z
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
