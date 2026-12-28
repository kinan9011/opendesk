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
updated-at: 2026-12-28T17:12:17.001Z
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

