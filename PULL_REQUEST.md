# Storefront foundation: catalogue, guest sessions, bilingual frontend, verification suite

Base: first commit `67a9e1d` (requirements). Head: `514d8b9` plus the files marked
"new in this PR" below. Nothing has been pushed; see "How to open this PR".

## Summary

This change takes Storefront from a Word-document user story to a working
foundation: requirements, architecture, a design review with 21 decisions, an
implementation plan, and the first built slice. That slice is a Spring Boot
catalogue API (search and detail in English and Hindi, seeded with 504
products), login-free guest sessions, and a Next.js frontend with an accessible
shell and search page. Alongside it is a verification suite that runs the tests
and also checks the documents, so the documents cannot drift from the code.

## Changes Made

### Documents (root)

- `requirements.md` - 45 requirements (FR-1.1 to FR-5.5, NFR-1 to NFR-9), guest-only, with security rules.
- `architecture.md` - components, diagrams (9 Mermaid), NFR table including NFR-8a to 8d.
- `design-review.md` - decisions D-1 to D-21 with owner acceptance.
- `impl-plan.md` - tasks T01 to T44 plus T15a, dependency order, progress table, tasks on hold.
- `code-review.md` - 15 findings, all fixed, plus a second round of 5 findings.
- `README.md` - layout, environment variables, endpoints, how to run the verification suite.
- `verification-report.md` - published result of the verification suite (refreshed by `--publish`).
- `docker-compose.yml` - PostgreSQL for local development (Redis removed, D-17). Untested: Docker is not installed here.
- `CHANGELOG.md` - **new in this PR**: what changed, in Keep a Changelog form.
- `PULL_REQUEST.md` - **new in this PR**: this description.
- `.github/pull_request_template.md` - **new in this PR**: the five sections and the reviewer checklist for later PRs.

### Build, CI and tooling

- `.github/workflows/ci.yml` - backend verify, document checks with dependency scan, frontend lint, types, tests, build, smoke, audit. Never run on GitHub.
- `.github/dependabot.yml` - weekly dependency updates for Maven and npm.
- `backend/pom.xml`, `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/maven-wrapper.properties`, `backend/.gitignore`, `backend/.gitattributes` - Maven build with JaCoCo gate (95% lines, 84% branches), wrapper so no Maven install is needed, line-ending rules.
- `backend/docs/migrations.md` - rules for writing safe migrations.
- `backend/tools/GenerateSeed.java` - generates the seed files so they can be rebuilt and reviewed.
- `frontend/package.json`, `frontend/package-lock.json`, `frontend/tsconfig.json`, `frontend/.gitignore`, `frontend/next.config.ts`, `frontend/global.d.ts` - Next.js 16 project, strict TypeScript, no framework header, image host allow-list.
- `frontend/eslint.config.mjs`, `frontend/vitest.config.mts` - lint with accessibility rules; test runner with coverage gate (97% lines, 95% functions, 92% branches).
- `frontend/messages/en.json`, `frontend/messages/hi.json` - English and Hindi text (Hindi needs human review, D-14).
- `frontend/scripts/smoke.mjs` - 31 end-to-end checks against a built app and a stand-in backend.
- `verify/package.json`, `verify/package-lock.json`, `verify/.gitignore`, `verify/.markdownlint-cli2.jsonc`, `verify/cspell.json` - tool versions and lint/spell settings.
- `verify/run-all.mjs` - runs the 15 steps and writes the report.
- `verify/docs/verify-docs.mjs`, `verify/docs/check-diagrams.mjs`, `verify/docs/check-encoding.mjs`, `verify/docs/selftest.mjs`, `verify/deps/osv-maven.mjs` - document checks (39), diagram parsing, encoding check, 38 damage scenarios, Maven vulnerability scan.

### Backend and frontend source (generated from `git ls-files`)

- **`backend/src/main/java/com/storefront/`** - Spring Boot entry point. Files: `StorefrontApplication.java`.
- **`backend/src/main/java/com/storefront/common/api/`** - One error body for every failure (`ApiError`), correlation id per request, plain-language messages that never leak Java class names (D-6). Files: `ApiError.java`, `ApiException.java`, `CorrelationIdFilter.java`, `GlobalExceptionHandler.java`.
- **`backend/src/main/java/com/storefront/common/config/`** - Web and application configuration. Files: `OpenApiConfig.java`, `TimeConfig.java`, `WebConfig.java`.
- **`backend/src/main/java/com/storefront/common/idempotency/`** - Idempotency-key handling so retried requests are safe (D-3). Files: `IdempotencyKey.java`, `IdempotencyKeyResolver.java`, `RequestHasher.java`.
- **`backend/src/main/java/com/storefront/common/money/`** - Discount arithmetic in whole paise, no floating point (NFR money rules). Files: `Discounts.java`.
- **`backend/src/main/java/com/storefront/common/ratelimit/`** - Atomic in-memory fixed-window limiter, used on session creation (D-18). Files: `FixedWindowRateLimiter.java`, `RateLimitConfig.java`, `RateLimitProperties.java`.
- **`backend/src/main/java/com/storefront/catalogue/importer/`** - Two-phase TSV catalogue importer (validate everything, then save) and start-up seed runner (FR-1.x). Files: `CatalogueImportException.java`, `CatalogueImporter.java`, `CatalogueSeedRunner.java`.
- **`backend/src/main/java/com/storefront/catalogue/`** - Product search and detail API with substring search (FR-1.1 to FR-1.4, D-15). Files: `Languages.java`, `ProductController.java`, `ProductDetailRepository.java`, `ProductDetailResponse.java`, `ProductSearchRepository.java`, `ProductSearchRequest.java`, `ProductSearchResponse.java`.
- **`backend/src/main/java/com/storefront/session/`** - Guest sessions: hashed token, `__Host-sid` cookie, CSRF header, renewal, cleanup, session rate limit (D-17, D-18). Files: `GuestSession.java`, `GuestSessionRepository.java`, `GuestSessionResolver.java`, `GuestSessionService.java`, `SessionCleanup.java`, `SessionConfig.java`, `SessionController.java`, `SessionCookies.java`, `SessionProperties.java`, `SessionTokens.java`.
- **`backend/src/main/resources/`** - Application configuration (sessions, rate limit, API-docs gate, seed switches). Files: `application.properties`.
- **`backend/src/main/resources/db/migration/`** - Flyway migrations V1 baseline, V2 catalogue, V3 guest sessions. Files: `V1__baseline.sql`, `V2__catalogue.sql`, `V3__guest_session.sql`.
- **`backend/src/main/resources/seed/`** - Seed catalogue: 504 products, 2,490 variants, 504 Hindi translations, 6 sellers, 7 categories. Files: `products.tsv`, `translations.tsv`, `variants.tsv`.
- **`backend/src/test/java/com/storefront/`** - Requirements acceptance tests and the test application that runs on embedded PostgreSQL. Files: `RequirementsAcceptanceIT.java`, `TestStorefrontApplication.java`.
- **`backend/src/test/java/com/storefront/catalogue/`** - Search, detail, import-validation, seed and fuzz tests. Files: `CatalogueImportValidationIT.java`, `CatalogueImporterIT.java`, `ProductDetailIT.java`, `ProductSearchIT.java`, `SearchRobustnessIT.java`, `SeedSearchIT.java`.
- **`backend/src/test/java/com/storefront/catalogue/importer/`** - Seed-runner integration test. Files: `CatalogueSeedRunnerIT.java`.
- **`backend/src/test/java/com/storefront/common/`** - API conventions, error handling, rate limiter, migrations, health, money and hashing tests. Files: `ApiConventionsIT.java`, `ApiDocsDisabledIT.java`, `DiscountsTest.java`, `ErrorHandlingIT.java`, `FixedWindowRateLimiterTest.java`, `HealthIT.java`, `MigrationIT.java`, `RequestHasherTest.java`.
- **`backend/src/test/java/com/storefront/session/`** - Session behaviour, concurrency, rate limit, cleanup and token tests. Files: `GuestSessionIT.java`, `SessionCleanupIT.java`, `SessionConcurrencyIT.java`, `SessionRateLimitIT.java`, `SessionTokensTest.java`.
- **`backend/src/test/java/com/storefront/testsupport/`** - Embedded PostgreSQL (pooled), fixtures, test controllers and base test classes. Files: `CatalogueFixture.java`, `ConventionsTestController.java`, `EmbeddedPostgresConfig.java`, `ErrorHandlingTestController.java`, `IntegrationTest.java`, `SessionTestController.java`, `StandardCatalogueTest.java`.
- **`frontend/src/`** - Proxy to the backend, global type declarations. Files: `proxy.test.ts`, `proxy.ts`.
- **`frontend/src/app/`** - Root layout, error and not-found handling. Files: `favicon.ico`, `globals.css`, `pages.test.tsx`.
- **`frontend/src/app/[locale]/`** - Localised layout and home page (English and Hindi), 404 page. Files: `layout.tsx`, `not-found.tsx`, `page.tsx`.
- **`frontend/src/app/[locale]/[...rest]/`** - Catch-all that returns a localised 404. Files: `page.tsx`.
- **`frontend/src/app/[locale]/search/`** - Search results page. Files: `page.tsx`.
- **`frontend/src/components/`** - Accessible shell: skip link, header, search form, language switcher, footer. Files: `Footer.tsx`, `Header.tsx`, `LanguageSwitcher.tsx`, `SearchForm.tsx`, `SiteShell.tsx`, `SkipLink.tsx`, `components.test.tsx`.
- **`frontend/src/i18n/`** - next-intl routing, request config and navigation helpers. Files: `locale.test.ts`, `locale.ts`, `messages.test.ts`, `navigation.ts`, `request.ts`, `routing.ts`.
- **`frontend/src/lib/`** - API client, guest-session client, exact money formatting, query handling and their unit tests. Files: `api.test.ts`, `api.ts`, `money.test.ts`, `money.ts`, `properties.test.ts`, `query.test.ts`, `query.ts`, `session.server.test.ts`, `session.test.ts`, `session.ts`.
- **`frontend/src/test/`** - Test setup, accessibility (axe) helpers and render helper. Files: `axe.ts`, `render.tsx`, `setup.ts`, `vitest-axe.d.ts`.

## Test Evidence

Run on committed `514d8b9`, a clean tree, with `node run-all.mjs` in `verify/`.
Full logs: `verify/reports/logs/`; summary: `verification-report.md`.
Result: **15 of 15 steps passed.**

Backend (`./mvnw -B verify`, embedded PostgreSQL 17, 93 s):

```text
[INFO] Tests run: 206, Failures: 0, Errors: 0, Skipped: 0
[INFO] All coverage checks have been met.
[INFO] BUILD SUCCESS
```

JaCoCo: 97.6% lines, 86.8% branches (gate 95% / 84%).

Frontend (Vitest, lint, types, build, `npm audit`):

```text
 Test Files  11 passed (11)
      Tests  112 passed (112)
Statements   : 99.3% ( 142/143 )
Branches     : 95.4% ( 83/87 )
Functions    : 100% ( 38/38 )
Lines        : 99.24% ( 132/133 )
found 0 vulnerabilities
```

Smoke test (built app, stand-in backend): `All smoke checks passed.` (31 checks:
language redirects, 404s in both languages, script text escaped, proxy keeps
cookies, CSRF header, `Set-Cookie` flags and status codes).

Dependencies and documents:

```text
130 Maven dependencies found (82 shipped, 48 test-only)
No known vulnerabilities in 130 dependencies.
Document checks: 39 passed, 0 warnings, 0 failed, 0 skipped (39 total)
9 diagrams checked, 0 invalid.
Self-test passed: all 38 situations behaved as expected.
```

Markdown lint, spell check and encoding check: 0 issues (143 files clean).

Bugs these tests caught while building are listed in `code-review.md` and
under "Fixed" in `CHANGELOG.md`. Mutation checks (cookie re-send, SKU rule,
rate limiter, stale cookie, byte-order mark, proxy address, return-window flag,
error-message leak, non-atomic limiter, floating-point money) were each
confirmed to make a test fail.

The new files in this PR (`CHANGELOG.md`, `PULL_REQUEST.md`, the template) were
checked by re-running the suite after adding them; see the report for that run.

## Known Limitations

- **Not built:** cart, checkout, orders, returns and tracking. Of 45
  requirements, 2 are built, 14 partly built, 22 planned and 7 on hold.
- **On hold by the owner:** pricing and coupons (T15, T15a), which blocks T19,
  T23 and T25. Login was dropped on purpose; guests only (D-17).
- **CI never ran on GitHub.** The workflow is untested and Dependabot needs
  repository settings to turn on. The same checks do run locally.
- **No remote and no PR yet.** All commits are on `master`; you asked to keep
  everything local.
- **Docker not installed.** `docker-compose.yml` is untested. Tests use embedded
  PostgreSQL instead.
- **Rate limiting** covers session creation only, is held in memory per server,
  and trusts `X-Forwarded-For` from private proxies (D-18). Several servers
  would each count separately.
- **Payment inside the database transaction** (D-4) is safe only for the mock
  gateway; it must change before a real one (T44).
- **Search** uses a substring match on name and brand; the description column is
  not indexed. Measured p95 is 114 ms at 504 products; re-check at real size.
- **Accessibility:** colour contrast is not machine-checked (T38). The responsive
  layout (NFR-6) is built but no automated test can judge it.
- **Hindi text** in the interface and seed has not had a native review (D-14).
- **Retention periods** need legal review (D-11); AWS account is not set up
  (D-12, B-5).
- **Four low-severity npm advisories** in the verification tooling (through
  markdownlint) are accepted; the suite fails only on moderate or worse.
- Reports of "Not Found": none. No requirement was left without a task.

## Reviewer Checklist

Complete before approving.

- [ ] The summary matches the change: foundation only, not a finished shop.
- [ ] Every file in "Changes Made" exists, and the reason for it is right.
- [ ] Evidence is from commit `514d8b9`; re-run `node run-all.mjs` in `verify/` and get 15 of 15.
- [ ] Backend coverage gate (95% / 84%) and frontend gate (97 / 95 / 92 / 97) were not lowered.
- [ ] Guest session: only the token hash is stored; cookie is `__Host-sid`, HttpOnly, Secure, SameSite=Lax.
- [ ] Creating a session is rate limited; a 429 carries `Retry-After`.
- [ ] State-changing calls without the CSRF header get 403 `CSRF_INVALID`.
- [ ] Search input is parameterised and escaped; no SQL is built from user text.
- [ ] Error bodies never show class names, stack traces or SQL.
- [ ] Money is in whole paise everywhere; no floating point.
- [ ] Return windows per category match D-10 (grocery 0 days).
- [ ] Seed and importer: bad files are rejected whole, with file, line and column.
- [ ] No secrets or personal data in the repository; `FlipkartRequirement.docx` is not tracked.
- [ ] Both languages render; skip link, landmarks and keyboard use work.
- [ ] Dependency scans show nothing moderate or worse (OSV and `npm audit`).
- [ ] `requirements.md`, `architecture.md` and `impl-plan.md` agree with each other and with the code.
- [ ] `CHANGELOG.md` entry is accurate.
- [ ] Each Known Limitation has an owner or a next step you accept.
- [ ] Decisions needing outside input (D-11 legal, D-12 AWS, D-14 Hindi) are assigned.

## How to open this PR

Nothing here has been pushed. When you are ready, in the repository root:

```text
git branch feature/storefront-foundation
git remote add origin <your-repository-url>
git push origin 67a9e1d:refs/heads/main
git push origin feature/storefront-foundation
gh pr create --base main --head feature/storefront-foundation --title "Storefront foundation: catalogue, guest sessions, bilingual frontend, verification suite" --body-file PULL_REQUEST.md
```

🤖 Generated with [Claude Code](https://claude.com/claude-code)
