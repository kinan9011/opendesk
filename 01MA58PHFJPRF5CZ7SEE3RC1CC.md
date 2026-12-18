---
id: 01MA58PHFJPRF5CZ7SEE3RC1CC
title: Merge upstream v0.4.27 into the fork
status: in-progress
ready: true
creator: Kinan
assignee: Kinan
goal: "Fork main contains every commit of upstream useopendesk/opendesk v0.4.27 (dd0df8d4) plus our mods, so we can release fork tag v0.4.27."
context: |-
  GitHub issue #23: upstream main has 113 commits the fork lacks (workflow upstream-watch.yml).
  Upstream main = tag v0.4.27 = dd0df8d40094315010f70e42ff8f13f7344b83c4.
  Fork last merged upstream at da63c8f3 (upstream v0.4.23), commit c4780627.
  Fork mods since: Android app, reply-from-alias, store publishing, release task, Android reply bar.
  MIGRATION CLASH: fork has 000786_android_clients and 000787_ticket_reply_alias; upstream has 000787_collab_follow_ups (up to 000810). Two files with one version: binary will not boot.
  Fork prerelease v0.4.23-beta.3 shipped fork 786/787, so those DBs sit at version 787 and would skip upstream 787.
  Checked: no upstream migration 788..810 references collab_follow_ups or reply_alias.
  Planned fix: rename fork migrations to 000811_android_clients and 000812_ticket_reply_alias (make them idempotent: IF EXISTS / IF NOT EXISTS); add 000813_collab_follow_ups_catch_up = upstream 787 body with IF NOT EXISTS, down is a no-op.
  Known file overlap with upstream: at least 37 files (internal/core, internal/email, .github/workflows, deploy/terraform, internal/appattest, internal/config, contracts/*, desktop lockfile). GitHub compare caps at 300 files, so real overlap may be larger.
  Do the work in a worktree (../.worktrees/opendesk-<id>), not the main checkout: it has uncommitted AGENTS.md and untracked .orca/.
  Merge with: git remote add upstream https://github.com/useopendesk/opendesk.git; git fetch upstream --tags; git merge v0.4.27. Lockfiles: regenerate, do not hand-merge.
  Commit style: 'feat(<ID>): merge upstream useopendesk/opendesk v0.4.27'. Do not push a tag. Do not open the PR (board pr=person); push the branch only.
definition-of-done: "git rev-list --count HEAD..v0.4.27 is 0 on the ticket branch (upstream tag fetched), fork mods kept, no conflict markers left"
tags:
  - upstream-sync
blocked-by: []
related: []
commits: []
created-at: 2026-12-18T19:05:12Z
updated-at: 2026-12-18T19:06:01Z
updated-by: Kinan
claimed-by: DZQ75T-44669
claimed-at: 2026-12-18T19:05:38Z
---

# Merge upstream v0.4.27 into the fork

## Definition of Done

- [ ] git rev-list --count HEAD..v0.4.27 is 0 on the ticket branch (upstream tag fetched), fork mods kept, no conflict markers left
- [ ] Migration clash fixed: fork migrations renumbered above 000810 and idempotent, 000813 catch-up for DBs at 787; scripts/check-migrations.sh --against origin/main --against v0.4.27 passes
- [ ] A fresh DB and a DB at version 787 (beta.3 shape) both migrate to the top version; collab_follow_ups and tickets.reply_alias exist; sessions_client_check allows android
- [ ] gofmt clean; go build ./... && go vet ./... pass; go test passes for internal/... and migrations/...
- [ ] web, admin typecheck and Android build/lint/unit tests pass after the merge
- [ ] pnpm qa in qa/ is green on the committed HEAD
- [ ] Fork-only pieces still wired: Android clients (contracts/native.md), reply alias, release task in Taskfile.yml, store publishing workflows
- [ ] Branch pushed to origin; PR body text prepared with 'Closes #23' for the person to open

## Options

- [ ] brainstorm
- [ ] planning

## Plan

<Steps, in order — filled in by the pre-process step, or by you.>

## Progress
- **2026-12-18 19:05 · Kinan** — dispatcher: no Herdr, workers run as subagents; started without --parent. Worktree /home/rukawa/projects/.worktrees/opendesk-3RC1CC branch feat/3rc1cc. Open decisions: none (context names ids, renumber plan, commit style).
