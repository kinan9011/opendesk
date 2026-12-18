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
updated-at: 2026-12-18T20:18:45Z
updated-by: Kinan
claimed-by: DZQ75T-44669
claimed-at: 2026-12-18T19:05:38Z
---

# Merge upstream v0.4.27 into the fork

## Definition of Done

- [x] git rev-list --count HEAD..v0.4.27 is 0 on the ticket branch (upstream tag fetched), fork mods kept, no conflict markers left
  proof: git rev-list --count HEAD..v0.4.27 = 0 at 6bd27910 (merge of dd0df8d4); git grep finds no conflict markers; fork Android/alias/FCM kept
- [x] Migration clash fixed: fork migrations renumbered above 000810 and idempotent, 000813 catch-up for DBs at 787; scripts/check-migrations.sh --against origin/main --against v0.4.27 passes
  proof: migrations/000811_android_clients, 000812_ticket_reply_alias (IF [NOT] EXISTS), 000813_collab_follow_ups_catch_up; scripts/check-migrations.sh --against origin/main --against v0.4.27 exits 0
- [x] A fresh DB and a DB at version 787 (beta.3 shape) both migrate to the top version; collab_follow_ups and tickets.reply_alias exist; sessions_client_check allows android
  proof: Real Postgres 16 (docker): fresh DB and a DB built with v0.4.23-beta.3 migrations (version 787) both reach 813 via db.Migrate (re-run no-op); collab_follow_ups, collab_follow_up_prefs, tickets.reply_alias exist; sessions_client_check and push_devices_platform_check allow android
- [x] gofmt clean; go build ./... && go vet ./... pass; go test passes for internal/... and migrations/...
  proof: gofmt -l empty; go build ./... and go vet ./... ok; go test -count=1 -p 1 ./... against Postgres: 81 packages ok, 0 failed (incl. internal/..., migrations)
- [x] web, admin typecheck and Android build/lint/unit tests pass after the merge
  proof: web and admin: pnpm typecheck (tsc -b) clean, web eslint clean, web vitest 2615 passed; android: ./gradlew assembleDebug lint testDebugUnitTest BUILD SUCCESSFUL, 4202 unit tests 0 failures (reply_not_delivered handled in NotificationKind, icon, hue, tone, strings.xml)
- [ ] pnpm qa in qa/ is green on the committed HEAD
- [x] Fork-only pieces still wired: Android clients (contracts/native.md), reply alias, release task in Taskfile.yml, store publishing workflows
  proof: diff e9bf9694..HEAD removes no Android code or Android contract text; Taskfile.yml release task (line 148) and android.yml play job / ios.yml testflight job unchanged; reply alias: migrations/000812, tickets/templates.go alias param, email/process.go, contracts/api.md reply_alias, Composer fromAlias; fork FCM/android_push/assetlinks kept in config.go and core/auth.go
- [ ] Branch pushed to origin; PR body text prepared with 'Closes #23' for the person to open

## Options

- [ ] brainstorm
- [ ] planning

## Plan

<Steps, in order — filled in by the pre-process step, or by you.>

## Progress
- **2026-12-18 19:05 · Kinan** — dispatcher: no Herdr, workers run as subagents; started without --parent. Worktree /home/rukawa/projects/.worktrees/opendesk-3RC1CC branch feat/3rc1cc. Open decisions: none (context names ids, renumber plan, commit style).
- **2026-12-18 19:14 · Kinan** — Merge of v0.4.27 in worktree (uncommitted until gates pass). 27 files conflicted, more than the context listed. Decision: upstream shipped its own Sign in with Apple (#825: POST /v1/auth/apple/native, APPLE_BUNDLE_IDS, web flow) that overlaps the fork's own (POST /v1/auth/apple, APPLE_SIGNIN_CLIENT_IDS, commit 56878819). Took upstream's Apple code everywhere (core/apple.go, oauth.go, config, iOS AppleSignIn/AuthFlowView/SignInFlow/AuthModels, contracts, terraform) and dropped the fork's Apple route and env var; kept fork Android/FCM/assetlinks, reply alias, de.swovo.opendesk defaults (APNS_TOPIC, apple_bundle_ids tf default). Consequence: iOS fork builds v0.4.23-beta.x call the old /v1/auth/apple and need the new build. Ported alias into upstream's refactored ticketVariables (tickets/templates.go); internal/email/process.go authFailed -> unverified (upstream rename). Tags: git fetch upstream --tags added upstream tags locally only; fork tags with the same name (v0.4.22 etc) were NOT overwritten and nothing is pushed. Go toolchain is not installed here: go/gofmt run in docker golang:1.27 (script in scratchpad), Postgres in docker postgres:16 on 55433.
