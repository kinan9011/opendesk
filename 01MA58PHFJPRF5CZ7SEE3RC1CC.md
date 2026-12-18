---
id: 01MA58PHFJPRF5CZ7SEE3RC1CC
title: Merge upstream v0.4.27 into the fork
status: signoff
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
commits:
  - 6bd27910
  - "64e92989"
created-at: 2026-12-18T19:05:12Z
updated-at: 2026-12-18T23:36:06Z
updated-by: Kinan
claimed-by: DZQ75T-580503
claimed-at: 2026-12-18T23:21:27Z
outcome-what: "Merged upstream v0.4.27 (dd0df8d4) into feat/3rc1cc: 27 conflicted files resolved (upstream's Sign in with Apple replaces the fork's own; fork Android/FCM/assetlinks, reply alias and de.swovo.opendesk defaults kept; alias ported into upstream's ticketVariables). Fork migrations renumbered to 000811 android_clients and 000812 ticket_reply_alias (idempotent) plus 000813 collab_follow_ups catch-up; lockfiles regenerated; Android handles the new reply_not_delivered notification. Branch pushed, PR body in a note."
outcome-why: "Upstream is 113 commits ahead and shares migration version 787 with the fork, so the binary would not boot; the fork needs to be at upstream's tag to release its own v0.4.27."
outcome-resolves: "GitHub issue #23. Checked in the merged tree: 0 commits of v0.4.27 missing; fresh DB and a DB at version 787 (beta.3 shape) both migrate to 813 on Postgres 16; go build/vet/test (all 81 packages) pass; web/admin typecheck, web lint and 2615 vitest tests pass; Android assembleDebug/lint/4202 unit tests pass; pnpm qa passes except the iOS xcodebuild step (no Mac here, DoD 6 left unticked). Four categories: concurrency (migrations are idempotent and re-run clean), error paths (re-running db.Migrate on migrated DBs is a no-op), unusual input (DB already at 787 or 813), permissions (no change to auth rules; upstream Apple checks kept)."
review-summary: "Full review on Opus of e9bf9694..64e92989 (merge 6bd27910 plus 64e92989), not a delta. The branch is fork main plus upstream v0.4.27 (dd0df8d4): rev-list HEAD..v0.4.27 is 0, no conflict markers. Read the conflict resolutions with git show --remerge-diff. 27 files conflicted. Upstream's Sign in with Apple replaces the fork's own: POST /v1/auth/apple and APPLE_SIGNIN_CLIENT_IDS are gone, and POST /v1/auth/apple/native plus APPLE_BUNDLE_IDS (terraform default de.swovo.opendesk) take their place. Existing fork Apple accounts still bind, because upstream uses the same (https://appleid.apple.com, subject) identity. The fork's Android pieces stay: FCM, android_push in /v1/auth/config, assetlinks, native clientState in the OAuth fail paths, and the PUSH_RELAY_SERVE FCM rule. The reply alias is ported into upstream's ticketVariables, outbound answerAs and patch.go's reset on a mailbox change, and process.go now uses upstream's unverified (same meaning as authFailed). Composer keeps from_alias next to upstream's emailedReplies and replyAllFor. Fork lines that disappeared (mail.go apple case, dompurify bump) are already in upstream. The iOS applesignin entitlement is kept once. Migrations: the fork's 786/787 moved to 000811 (DROP CONSTRAINT IF EXISTS) and 000812 (ADD COLUMN IF NOT EXISTS). 000813 matches upstream 000787_collab_follow_ups byte for byte apart from IF NOT EXISTS and is a no-op on down. No upstream 788-810 migration touches those tables. golang-migrate only applies versions above the current one, so this works. Checked here: a DB built from v0.4.23-beta.3 migrations (787) and a fresh DB both reach 813 clean, a re-run is a no-op, and pg_dump schemas are identical except reply_alias column position. go build/vet, gofmt and Go tests (core, config, appattest, tickets, email, domain, migrations) pass on Postgres 16. Web/admin tsc and 1236 ticket/lib vitest tests pass. 64e92989 adds the reply_not_delivered title to Android Events.kt."
review-gaps: |-
  note: edge: DoD 6 is unticked but met in substance: CI run 50383303223 on 64e92989 (fork PR #24) is green in every job, including iOS / Simulator build (Debug) and (Release), the one step pnpm qa could not run on Linux. Tick it with that run as proof, or the move into done is refused
  note: edge: the local tag v0.4.27 is upstream's annotated tag (e8243544, commit dd0df8d4) and is not on origin. task release refuses while it exists (Taskfile.yml:162). Run git tag -d v0.4.27 before tagging the fork release, and never push the local one
  note: edge: if the production tfvars in the state bucket still sets apple_signin_client_ids, remove it with scripts/tfvars.sh pull/push. The variable is no longer declared, so Terraform warns, and Sign in with Apple now reads apple_bundle_ids
  note: limit: the fork's own Sign in with Apple is replaced by upstream's. iPhone builds from the 0.4.23 prereleases read no native.apple_sign_in and hide the Apple button, so an account made with Apple alone cannot sign in from such a build until it is updated
  note: limit: on databases that came from the beta (787), tickets.reply_alias sits in a different column position than on fresh ones. No code reads tickets by position (no SELECT * or positional INSERT)
  note: elsewhere: upstream will number its next migrations 000811 and up, so the next upstream merge has to renumber the fork's 811-813 again (new ticket)
review-verdict: "accept: DoD 1-5, 7 and 8 verified independently (migrations rerun on Postgres 16 from a beta.3 DB and a fresh one, Go build/vet/tests, web/admin tsc and vitest). DoD 6 is met by green CI on 64e92989, iOS simulator builds included, but is not ticked yet. No blocker in the conflict resolutions or in upstream's Apple sign-in code"
review-round: 2
review-check: |-
  1. cd /home/rukawa/projects/.worktrees/opendesk-3RC1CC
  2. git rev-list --count HEAD..v0.4.27  -> 0
  3. git show --remerge-diff --format= 6bd27910 -- internal/ | less  -> how each conflict was resolved; no <<<<<<< left in the result
  4. ls migrations | grep -E '00081[1-3]'  -> 000811_android_clients, 000812_ticket_reply_alias, 000813_collab_follow_ups_catch_up (up and down)
  5. diff <(git show v0.4.27:migrations/000787_collab_follow_ups.up.sql) <(sed 's/IF NOT EXISTS //' migrations/000813_collab_follow_ups_catch_up.up.sql)  -> only the 3 comment lines at the top differ
  6. git grep -n -E 'APPLE_SIGNIN|apple_sign_in|"/v1/auth/apple"'  -> nothing
  7. gh run view 50383303223 --repo kinan9011/opendesk  -> every job green, including iOS / Simulator build (Debug) and (Release); then tick DoD 6 with that run as proof
  8. git tag -d v0.4.27  -> removes the local upstream tag before you run task release -- v0.4.27 after the merge
  9. scripts/tfvars.sh pull and grep apple_signin_client_ids  -> if it is there, delete the line and scripts/tfvars.sh push
review-verdict-gaps: |-
  note: edge: DoD 6 is unticked but met in substance: CI run 50383303223 on 64e92989 (fork PR #24) is green in every job, including iOS / Simulator build (Debug) and (Release), the one step pnpm qa could not run on Linux. Tick it with that run as proof, or the move into done is refused
  note: edge: the local tag v0.4.27 is upstream's annotated tag (e8243544, commit dd0df8d4) and is not on origin. task release refuses while it exists (Taskfile.yml:162). Run git tag -d v0.4.27 before tagging the fork release, and never push the local one
  note: edge: if the production tfvars in the state bucket still sets apple_signin_client_ids, remove it with scripts/tfvars.sh pull/push. The variable is no longer declared, so Terraform warns, and Sign in with Apple now reads apple_bundle_ids
  note: limit: the fork's own Sign in with Apple is replaced by upstream's. iPhone builds from the 0.4.23 prereleases read no native.apple_sign_in and hide the Apple button, so an account made with Apple alone cannot sign in from such a build until it is updated
  note: limit: on databases that came from the beta (787), tickets.reply_alias sits in a different column position than on fresh ones. No code reads tickets by position (no SELECT * or positional INSERT)
  note: elsewhere: upstream will number its next migrations 000811 and up, so the next upstream merge has to renumber the fork's 811-813 again (new ticket)
round: 2
back-from: signoff
back-by: person
back-count: 1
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
- [x] Branch pushed to origin; PR body text prepared with 'Closes #23' for the person to open
  proof: git push -u origin feat/3rc1cc ok (no tags pushed); PR body with 'Closes #23' stored as a jaira note on 3RC1CC

## Options

- [ ] brainstorm
- [ ] planning

## Plan

<Steps, in order — filled in by the pre-process step, or by you.>

## Progress
- **2026-12-18 19:05 · Kinan** — dispatcher: no Herdr, workers run as subagents; started without --parent. Worktree /home/rukawa/projects/.worktrees/opendesk-3RC1CC branch feat/3rc1cc. Open decisions: none (context names ids, renumber plan, commit style).
- **2026-12-18 19:14 · Kinan** — Merge of v0.4.27 in worktree (uncommitted until gates pass). 27 files conflicted, more than the context listed. Decision: upstream shipped its own Sign in with Apple (#825: POST /v1/auth/apple/native, APPLE_BUNDLE_IDS, web flow) that overlaps the fork's own (POST /v1/auth/apple, APPLE_SIGNIN_CLIENT_IDS, commit 56878819). Took upstream's Apple code everywhere (core/apple.go, oauth.go, config, iOS AppleSignIn/AuthFlowView/SignInFlow/AuthModels, contracts, terraform) and dropped the fork's Apple route and env var; kept fork Android/FCM/assetlinks, reply alias, de.swovo.opendesk defaults (APNS_TOPIC, apple_bundle_ids tf default). Consequence: iOS fork builds v0.4.23-beta.x call the old /v1/auth/apple and need the new build. Ported alias into upstream's refactored ticketVariables (tickets/templates.go); internal/email/process.go authFailed -> unverified (upstream rename). Tags: git fetch upstream --tags added upstream tags locally only; fork tags with the same name (v0.4.22 etc) were NOT overwritten and nothing is pushed. Go toolchain is not installed here: go/gofmt run in docker golang:1.27 (script in scratchpad), Postgres in docker postgres:16 on 55433.
- **2026-12-18 20:19 · Kinan** — PR body for the person to open (board pr=person; not opened, tag not pushed). Branch pushed: origin/feat/3rc1cc at 64e92989. Title: feat: merge upstream useopendesk/opendesk v0.4.27
- **2026-12-18 20:19 · Kinan** — DoD 6 left unticked on purpose: pnpm qa on committed HEAD 64e92989 passed every step except 'ios: xcodebuild', which cannot run on this Linux host (no xcodebuild). First run also failed 'terraform fmt and validate' only because my docker terraform shim had a bad plugin cache dir; rerun of make tf-check passed (fmt + validate for all roots). go/gofmt/terraform/mix/shellcheck ran through docker shims in the scratchpad; pnpm qa ran with them on PATH. Not ticked either: nothing else. Follow-up worth a ticket: next upstream merge must renumber fork migrations 811-813 again (upstream will use 811+). Also iOS Apple files are upstream's, uncompiled here.
- **2026-12-18 20:22 · Kinan** — review: done at 64e92989
- **2026-12-18 20:22 · Kinan** — report: merged upstream v0.4.27 into feat/3rc1cc (pushed, 2 commits 6bd27910..64e92989), migrations 811-813, review accept | signoff, context unknown (no cockpit) | open: DoD 6 (iOS xcodebuild needs macOS CI), person signoff, drop local tag v0.4.27 before fork tag, jaira 0.6.13 upgrade not asked
- **2026-12-18 20:26 · Kinan** — hunt report: 0 findings, none for the ticket | read whole: the migrations 000811-000813 and the fork code paths of the merge (config.go Apple and FCM fields, process.go reply alias, templates.go ticketVariables, messages.go from_alias, appattest category parsing, Android notification kinds and push strings); read as a combined diff: the other conflict files of the merge 6bd27910, plus 64e92989 | not checked: go and gradle are not installed here and web has no node_modules, so no build, vet or test run; upstream-only files of the 949-file merge were not read beyond the conflict files; the uncommitted AGENTS.md and .orca/ in the main worktree are tool output, not source, and were not hunted
- **2026-12-18 20:26 · Kinan** — bughunt: done at 64e92989 - 0 findings (0 change, 0 pre-existing) in 8 modules, first hunt; concurrency, error paths, input, permissions checked; files: android/app/src/main/kotlin/de/swovo/opendesk/core/model/Events.kt android/app/src/main/kotlin/de/swovo/opendesk/core/model/SettingsAccount.kt android/app/src/main/kotlin/de/swovo/opendesk/ui/notifications/NotificationsScreen.kt android/app/src/main/kotlin/de/swovo/opendesk/ui/theme/Semantic.kt android/app/src/main/res/values/strings.xml migrations/000811_android_clients.up.sql migrations/000812_ticket_reply_alias.up.sql migrations/000813_collab_follow_ups_catch_up.up.sql internal/config/config.go internal/core/auth.go internal/core/oauth.go internal/domain/load.go internal/email/process.go internal/helpdesk/tickets/templates.go internal/helpdesk/tickets/messages.go internal/appattest/appattest.go web/src/components/tickets/detail/Composer.tsx web/src/lib/api/endpoints.ts web/src/lib/queries.ts
- **2026-12-18 23:21 · Kinan** — review: re-run on Opus; round 1 review and bughunt ran on Sonnet. Full review, not delta. Fork PR #24 (feat/3rc1cc) is OPEN, not merged.
- **2026-12-18 23:33 · Kinan** — review: full Opus review of e9bf9694..64e92989 replaces the Sonnet round. Independently reran: beta.3 (787) DB and fresh DB to 813 on Postgres 16 with identical schemas, Go build/vet/tests, web/admin tsc and vitest. Found CI run 50383303223 on 64e92989 green including the iOS simulator builds, which settles DoD 6 in substance. gh without --repo resolves #24 to the upstream repo (a merged Stripe PR), so use --repo kinan9011/opendesk
- **2026-12-18 23:33 · Kinan** — review: done at 64e92989
- **2026-12-18 23:36 · Kinan** — hunt report: 0 findings, nothing left as bughunt notes | read whole: migrations 000811-000813 (plus upstream 000787_collab_follow_ups), internal/core/oauth.go, auth.go, apple.go (Apple config and identity binding), devices.go push modes, internal/email/process.go processInbound, internal/helpdesk/tickets/templates.go, messages.go PostMessage, patch.go ticket UPDATE, internal/domain/load.go TicketSelect/ScanTicket and its 3 callers, internal/appattest/appattest.go category parsing, internal/config/config.go push/Apple/Android sections, Android Events.kt and NotificationsScreen.kt (plus SettingsAccount.kt, Semantic.kt), web Composer.tsx reply/alias path; every conflict hunk of git show --cc 6bd27910 checked line by line. Ran: go build ./... and go vet (golang:1.27 container) OK; go test appattest, config, templates OK; DB tests internal/core, email, helpdesk/tickets, domain, migrations against postgres:17 OK; replayed the 0.4.23 prerelease upgrade path with psql (main's migrations to 787, then merged 788-813): collab_follow_ups, reply_alias and sessions_client_check with android all present, 811-813 down and up again clean; only upstream 000787 sits at or below 787 without being on main, and 813 covers it; web vitest src/components/tickets 374/374 and tsc --noEmit clean | could not check: production terraform.tfvars is not in git, so whether it still sets the removed apple_signin_client_ids instead of apple_bundle_ids (iPhone Sign in with Apple stays off until apple_bundle_ids is set); iPhone builds from before the merge call POST /v1/auth/apple, which is gone; they read native.apple_sign_in, now absent, so they hide the button rather than fail (read only, no device)
- **2026-12-18 23:36 · Kinan** — bughunt: done at 64e92989 - 0 findings (0 change, 0 pre-existing) in 11 modules, first hunt; concurrency, error paths, input, permissions checked; files: migrations/000811_android_clients.up.sql migrations/000811_android_clients.down.sql migrations/000812_ticket_reply_alias.up.sql migrations/000812_ticket_reply_alias.down.sql migrations/000813_collab_follow_ups_catch_up.up.sql migrations/000813_collab_follow_ups_catch_up.down.sql internal/core/auth.go internal/core/oauth.go internal/core/apple.go internal/core/passkeys.go internal/email/process.go internal/email/outbound.go internal/helpdesk/tickets/templates.go internal/helpdesk/tickets/messages.go internal/helpdesk/tickets/patch.go internal/domain/load.go internal/templates/context.go internal/appattest/appattest.go internal/config/config.go android/app/src/main/kotlin/de/swovo/opendesk/core/model/Events.kt android/app/src/main/kotlin/de/swovo/opendesk/ui/notifications/NotificationsScreen.kt web/src/components/tickets/detail/Composer.tsx

## Merge upstream useopendesk/opendesk v0.4.27

Closes #23

Brings the fork to upstream tag v0.4.27 (dd0df8d4, 113 commits since the v0.4.23 merge) so the fork can release its own v0.4.27 tag. `git rev-list --count HEAD..v0.4.27` is 0.

### Migration clash

Upstream's `000787_collab_follow_ups` and the fork's `000787_ticket_reply_alias` shared a version, and the fork's prerelease v0.4.23-beta.3 databases sit at version 787.

- Fork migrations renumbered above upstream's 000810 and made idempotent: `000811_android_clients`, `000812_ticket_reply_alias` (`IF [NOT] EXISTS`).
- `000813_collab_follow_ups_catch_up` is upstream's 787 body with `IF NOT EXISTS` for databases that skipped it; its down is a no-op.
- Checked on real Postgres 16: a fresh database and a database built from the v0.4.23-beta.3 migrations (version 787) both reach 813, with `collab_follow_ups`, `collab_follow_up_prefs`, `tickets.reply_alias` present and `sessions_client_check` / `push_devices_platform_check` allowing android. A second run is a no-op.
- `scripts/check-migrations.sh --against origin/main --against v0.4.27` passes.

### Conflicts and how they were resolved

27 files conflicted. The ones that were a decision:

- **Sign in with Apple.** Upstream shipped its own (#825: `POST /v1/auth/apple/native`, `APPLE_BUNDLE_IDS`, web flow, revocation), overlapping the fork's own (`POST /v1/auth/apple`, `APPLE_SIGNIN_CLIENT_IDS`). Upstream's is kept everywhere (Go, iOS, contracts, Terraform, docs) and the fork's route and variable are gone. The fork keeps `de.swovo.opendesk` as the `apple_bundle_ids` default. iOS builds from the 0.4.23 prereleases call the old route and need the new build.
- **Fork Android and push.** FCM, Android push mode in `/v1/auth/config` (`android_push`), assetlinks and the Android OAuth `clientState` are kept next to upstream's changes.
- **Reply alias.** `alias` on `GET /v1/tickets/{id}/variables` is ported into upstream's refactored `ticketVariables`; the composer keeps its alias pick next to upstream's new ticket variables and reply-all changes. `process.go` uses upstream's renamed `unverified` for the alias update.
- **App Attest.** Upstream's category parsing is kept; the fork's extensions-without-flag parsing and the Apple guide vector test stay.
- **Lockfiles** regenerated with pnpm (`web`, `desktop`); the desktop overrides stay on the fork's newer `tar` and `cross-spawn`.
- **New upstream notification type `reply_not_delivered`** is handled in the Android app (title, icon, tone, push strings), as `TestAndroidHasPushStrings` requires.

### Checks

- `gofmt`, `go build`, `go vet` clean; `go test -count=1 -p 1 ./...` against Postgres 16: all packages pass.
- web and admin `tsc -b`, web eslint and vitest pass.
- Android `assembleDebug lint testDebugUnitTest` passes.
- `pnpm qa` on the committed branch: go, migrations, web, admin, site, docs, desktop, qa, realtime, android, terraform and installer checks pass. The iOS `xcodebuild` step could not run on the Linux machine that prepared this; the iOS files were merged by taking upstream's Sign in with Apple files whole, so CI on a Mac runner is the first compile of them.

### Not done

- The fork's `v0.4.27` tag is not pushed; cut it after merge with `task release -- v0.4.27`.
- Upstream will number its next migrations 000811 and up, which the fork now uses for 811 to 813. The next upstream merge has to renumber again.
