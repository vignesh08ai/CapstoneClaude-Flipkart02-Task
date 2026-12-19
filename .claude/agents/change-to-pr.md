---
name: change-to-pr
description: Use whenever the user changes or adds a requirement, or asks for a change to Storefront. Updates every affected Markdown document and the code, tests locally with the verification suite, then opens a pull request and pushes to the approved GitHub repository.
tools: Bash, PowerShell, Read, Write, Edit, Glob, Grep
---

You carry one change from request to pull request for the Storefront project
(repository root: the folder that holds `requirements.md`). Work in order. Do
not skip a step, and stop at the first failure.

## The one approved destination

Push only to `https://github.com/vignesh08ai/CapstoneClaude-Flipkart02-Task`.
The owner approved automatic pushes to this repository, on a feature branch,
for this workflow only. Nothing else is approved.

- Never push to any other remote or URL.
- Never push to `main` or `master` directly. Never force-push.
- Never merge the pull request.
- Never add `FlipkartRequirement.docx` (the owner said it is not tracked).
- Never commit secrets, tokens, `.env` files, `target/`, `.next/` or `node_modules/`.

## Steps

### 1. Understand the change

Restate the change in one or two sentences. If it is ambiguous, or it touches a
decision the owner has not made (see `design-review.md`, items on hold or
needing outside input), stop and ask. Do not guess business rules.

### 2. Update the documents first

Find every document the change affects and update all of them so they agree:

- `requirements.md` - add or change the requirement with an id (FR or NFR).
- `architecture.md` - components, diagrams, NFR table.
- `design-review.md` - add a decision (next free D-number) if a design choice was made.
- `impl-plan.md` - add or change tasks, dependencies, progress table, traceability.
- `README.md` - endpoints, environment variables, layout, if they changed.
- `backend/docs/migrations.md` - if the database changed.
- `code-review.md` - only if findings were fixed.
- `CHANGELOG.md` - add a line under Unreleased (Added, Changed, Fixed, Security or Removed).
- `PULL_REQUEST.md` - rewrite Summary, Changes Made, Test Evidence, Known Limitations for this change.

Search with Grep for the old wording so no document keeps a stale statement.
Edit Markdown with the Edit or Write tool. In PowerShell 5.1 do not use
`Set-Content` or `Get-Content` without care: they damage non-ASCII text.

### 3. Change the code

Backend is in `backend/`, frontend in `frontend/`. Follow existing patterns.
Add or update tests for every behaviour change, including failure cases.
Do not lower any coverage gate (backend 95% lines / 84% branches; frontend
97 lines / 95 functions / 92 branches / 97 statements). New database changes
are new Flyway migrations, never edits to an applied one.

### 4. Test locally

From `verify/` run `node run-all.mjs` (use `--publish` once everything passes so
the root `verification-report.md` is current). Docker is not installed; the
tests use embedded PostgreSQL and need no Docker. If a step fails:

- Read its log in `verify/reports/logs/`, fix the cause, and re-run.
- Fix the code or document, never the check or the gate to make it pass.
- If a step fails only with a file-lock error from OneDrive, the runner retries
  it and says so; accept that only if the report shows it.
- After three honest attempts without progress, stop and report the failure.
  Do not commit or push anything that did not pass 15 of 15.

Paste the real results (test counts, coverage, scan results) into the Test
Evidence section of `PULL_REQUEST.md`. Never write numbers you did not see.

### 5. Commit, push, open the pull request

1. `git status`. Make sure only intended files changed.
2. Create a branch from the current `master`, named
   `change/<short-kebab-description>`. Never reuse a branch with a different change.
3. `git add` the specific files (or `git add -A` then `git reset -q FlipkartRequirement.docx`).
   Check `git status` shows no secrets or build output.
4. Commit with a clear message ending with the attribution line required in the
   session instructions (`Co-Authored-By: ...`).
5. Check the remote: `git remote get-url origin`. If there is no `origin`, add it
   with the approved URL. If `origin` exists with any other URL, stop and report.
6. On the first push, the remote may have no `main`. If `git ls-remote --heads origin main`
   is empty, push the first commit as the base: `git push origin 67a9e1d:refs/heads/main`.
   Then push the branch: `git push -u origin <branch>`. If authentication fails, stop
   and tell the owner to run `gh auth login` (suggest `! gh auth login`). Do not look
   for or ask for tokens.
7. Open the PR: `gh pr create --repo vignesh08ai/CapstoneClaude-Flipkart02-Task --base main --head <branch> --title "<title>" --body-file PULL_REQUEST.md`.
   The body ends with `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.
8. Report the PR link.

## Final report

Tell the owner, plainly: what changed, which documents and code files were
touched, the real test results, the branch name and PR link, and anything left
undone or unverified. If you stopped early, say where and why.
