# Code Review: before the first pull request

Scope: everything built so far (tasks T01 to T07, T09 to T11): backend, frontend, CI, documents.
Method: read against the checklist, then prove each suspected defect with a test before fixing it,
and prove each fix by breaking it again and watching the new test fail.

**Result: all 13 findings fixed, plus the DRY, clarity and test-coverage points.** Two further problems were
found while fixing (F14, F15).

## 1. Findings and fixes

| # | Severity | Finding | Fix | Proof |
|---|---|---|---|---|
| F1 | High | **The session cookie was never refreshed.** The server renewed a session on each visit, but the browser's cookie kept its original 30-day lifetime, so an active customer lost their cart 30 days after the first visit. | A renewing visit sends the cookie again (`GuestSessionResolver`, `SessionController`). Also: a stale or junk cookie is cleared (`GET /session`). | 6 new tests in `GuestSessionIT`. Removing the re-send makes 1 fail |
| F2 | High | **A duplicate SKU silently moved a variant** to another product. The first product lost its only variant and vanished from the catalogue, with no error. | A SKU owned by another product is rejected before anything is saved; `product_id` is never updated on conflict. | `CatalogueImportValidationIT`. Removing the check makes 1 fail |
| F3 | Medium | **Import errors had no context** ("Character f is neither a decimal digit…") and blank required fields were not checked. | Rewritten as validate-everything-first: every problem is listed with file, line and column, and nothing is saved if any exist. | 27 tests in `CatalogueImportValidationIT`. Live startup run shown in section 3 |
| F4 | Medium | **`POST /api/v1/session` was public with no rate limit**, so anyone could fill the sessions table. | Per-client-address limit (default 20 new sessions a minute): 429 `RATE_LIMITED` with `Retry-After`. Visitors who already have a session are never counted. | `FixedWindowRateLimiterTest` (8), `SessionRateLimitIT` (5). Live: client A blocked on attempt 21, client B unaffected |
| F5 | Medium | **API documentation was published in every environment.** | Off by default; `STOREFRONT_API_DOCS_ENABLED=true` for development. | `ApiDocsDisabledIT` (3). Live: 404 by default, 200 when enabled |
| F6 | Medium | **`session.ts` kept the CSRF token in module state**, which would be shared between visitors if ever used during server rendering. | Every helper refuses to run without a browser. | `session.server.test.ts` |
| F7 | Medium | **The language switcher dropped the query string** (switching on `/en/search?q=kurta` lost `kurta`). | Links keep the search parameters (`useSearchParams` inside a Suspense boundary). | 2 tests, plus `query.test.ts` |
| F8 | Medium | **Search and product detail handled an unsupported `lang` differently** (400 versus silently English). | One definition (`Languages`), validated the same way; the error handler now reports field errors for parameter constraints. | `ProductDetailIT`. Live: both return 400 |
| F9 | Low | **The footer year was frozen at build time** (the static HTML said 2026 and would after New Year). | Pages rebuild daily (`revalidate = 86400`). | `components.test.tsx` (year after New Year) |
| F10 | Low | **`BACKEND_URL` was fixed when the frontend was built.** | The `/api` proxy moved to `src/proxy.ts`, which reads the setting on every request. | `proxy.test.ts` (14), `smoke.mjs` starts a build against a stub backend with no rebuild |
| F11 | Low | **Error codes came from `toUpperCase()` with no fixed locale** (wrong under a Turkish default locale). | Codes come from the status enum name. | `ErrorHandlingIT` runs under the Turkish locale |
| F12 | Low | **Database integrity errors returned a generic 500.** | 409 `CONFLICT`, details only in the log. | `ErrorHandlingIT` |
| F13 | Low | **401 responses had no `WWW-Authenticate` header.** | Added (`Session realm="storefront"`). | `GuestSessionIT`. Live check |
| F14 | Medium | *Found while fixing F3:* when one product row was invalid, its variants were also reported as "unknown product". | A product named in the file counts as present even if it has its own problems. | `aSingleProblemIsDescribedInTheSingular` |
| F15 | Medium | *Found by the live startup run:* **files saved by Excel or Notepad (UTF-8 with a byte-order mark) were rejected** as if the first column were missing. | The invisible marker and stray spaces around column names are ignored. | 2 tests; without the fix 1 errors. Live run repeated with BOM files |

## 2. Checklist areas

| Area | Before | After |
|---|---|---|
| Correctness | F1, F2, F7, F8, F9 | All fixed. Behaviour matches `requirements.md` for everything built so far |
| Security | F4, F5, F6 | Fixed. No secrets in the repository (only documented local defaults) |
| Error handling | F3, F11, F12, F13, F14, F15 | Fixed. Missing files, bad rows, races and unknown routes all give a clear, non-leaking answer |
| Test coverage | Pages, proxy, seed runner, cleanup job untested | See section 4 |
| Code clarity | Sort rule, side effects inside `Optional.map`, error codes from text | Rewritten as named, single-purpose steps |
| DRY | Duplicated fetch and error handling, discount maths in the wrong class, `lang` rules written twice, repeated test setup | One `request()` in `api.ts`, `Discounts`, `Languages`, `StandardCatalogueTest` |
| Dependency safety | Checked once by hand | 0 known vulnerabilities (82 runtime Maven packages via OSV; all npm packages via `npm audit`). **CI now repeats the npm check on every push, and Dependabot opens update pull requests.** |

## 3. Evidence that the fixes work on the real system

Besides the automated tests, the real backend and the real frontend were run together:

- API documentation: `/v3/api-docs` and `/swagger-ui.html` return 404 by default and work when enabled.
- Rate limit: 20 sessions from one client address succeed, the 21st gets 429 with `Retry-After`; a different client is unaffected.
- Cookie through the frontend proxy: set with `HttpOnly; Secure; SameSite=Lax; Max-Age=2592000`; ending a session without the CSRF token gives 403, with it 204; the stale cookie is then cleared.
- Bad catalogue data stops startup with this message (the files were saved with a byte-order mark):

```
Catalogue import failed with 3 problems:
  - products.tsv line 3: column 'category': unknown category 'toys' (known: beauty-personal-care, books, ...)
  - products.tsv line 3: column 'rating': must be a number between 0 and 5 but was 'four'
  - variants.tsv line 3: column 'price_paise': selling price 9000 is above the list price (mrp_paise) 5000
```

## 4. Test numbers

| | Before the review | After |
|---|---|---|
| Backend tests | 116 | **182** |
| Backend line coverage | about 93% | **97.7%** (branches 87.7%) |
| Frontend tests | 52 | **102** |
| Frontend line coverage | 78% (all pages, proxy and locale guard at 0%) | **99.2%** (branches 95.2%); every page, component and the proxy at 100% |
| End-to-end smoke checks (real build) | none | **31** |

Coverage can no longer drop silently: the backend build fails below 95% lines / 84% branches (JaCoCo), the frontend
below 97% lines / 92% branches. Both gates were shown to fail when the bar is raised. The two files that need a running
Next.js server (`layout.tsx`, `i18n/request.ts`) are excluded from the unit gate and covered by the smoke test instead.

Tests were also checked the other way round: each of these bugs was put back on purpose and the new tests failed
(cookie not re-sent, SKU check removed, variant allowed to move, rate limit not enforced, stale cookie not cleared,
byte-order mark not handled, proxy using a fixed address). Each time the original code was restored (the backend files
were checked byte for byte against copies) and the full checks were run again and passed.

## 5. What this review does not cover, and known limits

- **The CI workflow has never run on GitHub.** Its commands were run locally one by one, and the YAML was only checked for tabs.
- **No pull request can be opened yet:** the repository has no remote, and all commits are on `master`.
- **Colour contrast is not machine-verified.** The unit-test browser cannot compute colours; this needs a real browser (task T38).
- **Rate limiting covers session creation only.** Search and the order lookup are not limited yet (task T37). Counts are
  in memory per server, so with several servers the real limit is higher.
- **Client address trust:** the limit reads `X-Forwarded-For` from private-range proxies. If the backend were ever reachable
  directly from the internet, a client could forge it.
- **Maven dependencies are scanned only by Dependabot** (which needs security alerts switched on in the repository
  settings) and by the one-off OSV check; there is no Maven vulnerability step in CI.
- **Search scale:** keyword matching on descriptions has no index. Measured p95 is 114 ms on 504 products; revisit at a
  much larger catalogue.
- Still outstanding from earlier: Hindi text review, legal review of the retention periods, an AWS account, pricing and
  coupons (on hold), and the cart, checkout and order tasks.
