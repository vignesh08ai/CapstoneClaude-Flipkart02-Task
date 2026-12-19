# Changelog

All notable changes to Storefront are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The project has not
had a release yet, so everything sits under Unreleased.

## [Unreleased]

### Added

- Requirements (`requirements.md`), architecture (`architecture.md`), design
  review with 23 recorded decisions (`design-review.md`) and a dependency-ordered
  implementation plan of 45 tasks (`impl-plan.md`).
- Spring Boot 4.2.1 backend on Java 21 with Flyway migrations (baseline,
  catalogue, guest sessions), a single error body with correlation id,
  idempotency keys and an OpenAPI description that is off unless switched on.
- Catalogue: product search (substring match, filters, sorting, paging) and
  product detail in English and Hindi; a two-phase TSV importer that reports
  file, line and column for every problem; a seed of 504 products, 2,490
  variants, 6 sellers and 7 categories with per-category return windows.
- Guest sessions without login: random 256-bit token (only its SHA-256 hash is
  stored), `__Host-sid` cookie, CSRF header, 30-day lifetime renewed at most
  once an hour, expired-session cleanup, and a limit of 20 new sessions per
  minute per client.
- Next.js 16 frontend with English and Hindi routes, an accessible page shell,
  search page, runtime `/api` proxy to the backend and an exact money formatter.
- 206 backend tests and 227 frontend tests, with coverage gates (backend 95%
  lines and 84% branches; frontend 97% lines and 92% branches).
- Verification suite in `verify/` (15 steps): tests, dependency vulnerability
  scan, document structure and consistency checks, diagram parsing, encoding
  check, Markdown lint, spell check and a self-test that damages the documents on
  purpose to prove the checks notice.
- CI workflow, Dependabot configuration, a PostgreSQL `docker-compose.yml` and a
  pull request template.

- Search results page (T13, FR-1.1 to 1.3): product cards with picture, price, M.R.P. and
  percentage off, rating and out-of-stock mark; filter panel (category, brand, price range,
  rating) and sorting driven by the page address so it works without JavaScript; paging;
  empty and error states; English and Hindi text (Hindi pending review, D-14).
- Product detail page (T14, FR-1.4 to 1.6) at `/en/products/{id}` and `/hi/products/{id}`:
  images, brand, seller, key specifications, price with M.R.P. and percentage off, stock
  state, return window or "Not returnable", and a variant chooser made of plain links
  (`?variant=ID`) that works without JavaScript. Sold-out variants are marked; Add to cart is
  disabled with a note until the cart exists (T17). Unknown ids show the localised not-found
  page and a failing backend shows a plain error. Product titles in search results now link
  to this page. Hindi text pending review (D-14).

### Changed

- The document check "Limits and languages documented in README match the code" now reads the
  100-character keyword cut from `frontend/src/lib/catalogue.ts`, where it is made once, instead
  of a copy in the search page; the self-test damages that line to prove the check notices.

### Fixed

Found by code review and the verification suite before this first change set:

- Session cookie was not re-sent when a session was renewed.
- A SKU could move from one product to another during import.
- Import errors did not say which file and line caused them.
- Error messages for bad parameters exposed Java class names.
- Prices above about 10 trillion rupees were off by one paisa.
- Catalogue import files saved with a byte-order mark were rejected.
- The language switcher dropped the search text.
- Footer year could go stale on a long-running server.
- Several documents contradicted each other (rule names, dependency order,
  error body shape, Redis still mentioned after it was dropped).

### Security

- Session tokens are never stored, only their hash; the cookie is HttpOnly,
  Secure, SameSite=Lax and host-bound.
- State-changing session calls need the CSRF header.
- Rate limit on session creation; 429 responses carry `Retry-After`.
- Search input is escaped, parameterised, and fuzz-tested (700 requests).
- No known vulnerabilities in the 130 Maven dependencies (OSV) or the frontend
  (`npm audit`).

### Removed

- Redis from the first release (sessions live in PostgreSQL, decision D-17).
  Login, OTP and Redis-related tasks T08, T16 and T18 were dropped from the plan.

### Not yet built

- Pricing and coupons (T15, T15a) are on hold, which also holds cart pricing,
  checkout and coupon tasks (T19, T23, T25). Cart, checkout, orders, returns
  and tracking are not built. See "Known Limitations" in `PULL_REQUEST.md`.
