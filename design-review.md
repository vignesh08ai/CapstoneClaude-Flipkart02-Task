# Design Review: Architecture

Reviewed: `architecture.md` (commit `82af5e0`) against `requirements.md`.
Reviewer role: senior reviewer, before any production code is written.
Outcome: **approved with changes.** All "Fixed" items are applied in `architecture.md`.

## 1. Verdict

The overall shape is sound: a modular monolith on PostgreSQL fits 100 concurrent users, and the conditional-`UPDATE` approach to stock is correct. The review found **4 high-severity issues**, **8 medium** and **4 low**. The high ones were correctness gaps, not style points.

## 2. Findings

Severity: **High** = would cause wrong behaviour or a rework of the design. **Medium** = a gap that would surface during build. **Low** = clarity or hygiene.

| # | Sev | Finding | Resolution | Status |
|---|---|---|---|---|
| F-1 | High | **Payment call sits inside the DB transaction** (sequence 6.2), holding inventory row locks during an external call. Fine for a mock, a bottleneck and failure source with a real gateway. | Owner chose to keep the single transaction for the mock (D-4). Added a 3 s timeout, void-on-commit-failure, and an explicit rule that the flow **must be redesigned before a real gateway**. | Accepted with constraint |
| F-2 | High | **Multi-seller carts not handled.** The user story shows seller info, but the design had one status per order. Items from different sellers ship separately. | Split into **one sub-order per seller**; status, cancel and tracking move to `SUB_ORDER` (D-1). | Fixed |
| F-3 | High | **Redis contradiction.** Guest carts were stored in Redis, yet the document said the system stays correct if Redis is lost. Guest carts would be lost, breaking FR-2.3. | Owner chose to keep guest carts in Redis (D-2). The text now says Redis is the source of truth for guest carts, requires AOF persistence and a failover replica, and lists the availability impact. | Fixed (risk accepted) |
| F-4 | High | **Scheduler runs on every instance.** With 2+ app instances the status simulator would fire twice and double-advance orders. | Added ShedLock (PostgreSQL lock) to the scheduler. | Fixed |
| F-5 | Medium | **Return window is per category, but returns were per order.** One order can mix categories, and later config changes would alter old orders. | Returns are now per order line with a quantity; `return_window_days` is copied onto the line at placement. | Fixed |
| F-6 | Medium | **State machine incomplete.** No return states beyond one box, no rejected return, no failed delivery, and Delivered was both terminal and returnable. | Separate return-request state machine; added `DeliveryFailed`. | Fixed |
| F-7 | Medium | **Race between cancel and "Shipped" event.** Both could succeed and leave stock restored for a shipped item. | Optimistic locking on `SUB_ORDER.version`; stock restore in the same transaction as the cancel. | Fixed |
| F-8 | Medium | **No price re-validation at checkout.** A price can change between add-to-cart and order. | Checkout re-validates prices and stock; on change returns 409 with new totals. | Fixed |
| F-9 | Medium | **Payment was one-to-one with order.** Retrying after a failed attempt needs several payment rows. | `ORDER` to `PAYMENT` is now one-to-many. | Fixed |
| F-10 | Medium | **Idempotency key weak.** Reusing a key with a different payload would return a wrong order. | Key unique per user/session, plus `request_hash` check. | Fixed |
| F-11 | Medium | **Internal status endpoint unauthenticated.** Anyone who reached it could mark orders Delivered. | Service credential required; not routable from the internet. | Fixed |
| F-12 | Medium | **Hindi content and search.** No place for Hindi product text, and PostgreSQL has no Hindi stemming. | Added `PRODUCT_TRANSLATION` with English fallback; search uses `simple` config plus `pg_trgm` for Hindi (basic quality accepted for MVP). | Fixed (limitation noted) |
| F-13 | Low | Money type not stated; floating point risk. | Integer paise (`bigint`) throughout. | Fixed |
| F-14 | Low | Ratings had a column but no source. Reviews are not in the requirements. | Documented as seeded/imported data. | Fixed |
| F-15 | Low | Frontend left as "Next.js or Vite SPA". Product pages benefit from server rendering (SEO, first paint). | Next.js chosen. | Fixed |
| F-16 | Low | No RPO/RTO, no personal-data handling (phone, email, address). | RPO <= 5 min, RTO <= 1 h; encryption at rest, no PII in logs, retention period needed (DPDP Act). | Fixed |

## 3. Agreed Design Decisions

| ID | Decision | Rationale | Decided by |
|---|---|---|---|
| D-1 | One sub-order per seller; status, cancel and tracking per sub-order; returns per order line | Sellers ship separately; per-category return windows | Owner |
| ~~D-2~~ | ~~Keep Redis, with guest carts stored in it~~ **Superseded by D-17** | | Owner |
| D-3 | Backend: Java 21 + Spring Boot | Transaction support, mature ecosystem | Owner |
| D-4 | Keep a single transaction for stock deduction and payment, **for the mock gateway only**; redesign to reserve, pay, confirm before any real gateway | Simplest correct design today; known limit recorded | Owner |
| D-5 | Frontend: Next.js with server-side rendering | SEO and performance for product pages | Reviewer, accepted by owner |
| D-6 | Optimistic locking on sub-order status changes | Prevents cancel/ship races | Reviewer |
| D-7 | Money as integer paise | Avoids rounding errors | Reviewer |
| D-8 | RPO <= 5 min, RTO <= 1 hour | Not given in requirements; sensible for 99.9% | Reviewer, accepted by owner |
| D-9 | Discount and delivery rules as in FR-2.5 to 2.10, with the rounding and refund assumptions | Defined by owner; assumptions adopted | Owner |
| D-10 | Return windows per category table (requirements.md, section 5) | Recommended defaults adopted on owner's request | Owner (delegated) |
| D-11 | Personal-data retention: 7 years for order records, anonymise PII after 3 years | Recommended default; **legal review needed** | Owner (delegated) |
| D-12 | AWS, ap-south-1 (Mumbai) | Data stays in India; fits the architecture | Owner (delegated) |
| D-13 | Generated seed catalogue (about 500 products), CSV import for real data later | No real data supplied | Owner (delegated) |
| D-14 | Hindi: human-translated UI, machine-translated seed text sampled by a Hindi speaker | Balances cost and quality | Owner (delegated) |
| D-17 | **Guest sessions only: no registration or login.** The session, cart and "my orders" list are stored in PostgreSQL; Redis is dropped from the first release and may return later only as a cache. Supersedes D-2. Removes tasks T08, T16 and T18 | Owner asked for guest sessions only. PostgreSQL storage can be tested today (no Docker), removes Redis as an availability dependency and as a second stateful service | Owner |
| D-18 | Session creation is rate limited per client address: a fixed window held in memory on each server (default 20 a minute), the address taken from `X-Forwarded-For` only for trusted private-range proxies. Redis stays out of the first release | Simple, needs no new service, and enough to stop one client filling the table. Known limit: with N servers the effective limit is N times higher | Implementer (code review F4); accepted by owner |
| D-19 | The `/api` proxy lives in `src/proxy.ts` and reads `BACKEND_URL` on every request, instead of a build-time rewrite | One build runs in every environment; proven by the smoke test | Implementer (code review F10); accepted by owner |
| D-20 | Quality gates in the build: backend coverage 95% lines / 84% branches, frontend 97% lines / 92% branches; `npm audit` and an end-to-end smoke test in CI; Dependabot. Limits may be raised, never lowered to make a build pass | Stops the gaps found in the code review from returning | Implementer (code review); accepted by owner |
| D-22 | The search results page (T13) is rendered on the server and filters are a plain GET form, not client-side state. Every choice is in the URL: price in whole rupees (converted to paise by the page), page counted from 1. Values the API would reject (bad slug, negative price, unknown sort) are dropped, and a minimum price above the maximum is swapped, so an edited address shows results instead of an error. A product title is not yet a link, because the detail page is T14. A backend failure shows a plain error with a retry link | Products must be in the HTML for search engines and slow phones; a GET form works with no JavaScript (NFR-5, NFR-6) and gives shareable addresses. Swapping prices and dropping bad values are interface choices, not business rules | Implementer; Hindi text pending D-14 review |
| D-23 | The product detail page (T14) is rendered on the server at `/[locale]/products/[id]`, and the chosen variant is the `variant` parameter of the address (`?variant=ID`). Variants are shown as a list of ordinary links, one per size/colour combination, not as two separate size and colour pickers, so choosing one needs no JavaScript and the address can be shared. An unknown or invalid variant shows the default (the cheapest in stock, else the first). A product id that is not a positive whole number of up to 15 digits is a 404 without asking the backend; the backend's own 404 shows the localised not-found page; any other failure shows a plain error with a retry link. The page shows a disabled Add to cart for every variant, with a note, until the cart exists (T17); sold-out variants are marked and say they cannot be added (FR-1.6). Images are the product's own and do not change with the variant, because the API does not say which image belongs to which variant (the `variant_id` column exists but is not returned or filled by the seed) | Server rendering and plain links meet NFR-5 and NFR-6 and give shareable addresses, as for search (D-22). A flat list is exact for the data (about 5 variants per product) and avoids inventing combinations that do not exist. Showing no cart button at all would hide FR-1.6; a working one would be building T17 early | Implementer; Hindi text pending D-14 review; per-variant images need a backend change if wanted |
| D-21 | A verification suite lives in `verify/`. One command (`node run-all.mjs`) runs every test, the coverage gates, the dependency checks and a set of document checks (structure, references, consistency, traceability, facts, diagrams, Markdown style, spelling, encoding), and writes `verification-report.md`. The document checks and the Maven vulnerability scan also run in CI | The code review showed that documents drift from the code (stale statements, wrong numbers) in ways nobody notices by reading. Checking them automatically, and checking the checkers with deliberate mistakes, keeps them honest | Implementer, accepted by owner |
| D-16 | Frontend uses `next-intl` instead of `react-i18next`, URLs always start with the language (`/en`, `/hi`), and the browser reaches the backend through a Next.js rewrite of `/api/*` (same origin, no CORS). Changed during implementation (T06) | `next-intl` supports server components and language-prefixed routes directly. Same origin keeps the session cookie and CSRF protection (T07) simple | Implementer, accepted by owner |
| D-15 | Keyword search uses `pg_trgm` substring matching, not `tsvector` full-text search. Changed during implementation (T10) | Full-text search with the `simple` config only matches whole words, so "shoe" would not find "Shoes". Substring matching supports partial words and Hindi. Measured p95 114 ms on the 504-product seed | Implementer, accepted by owner |

## 3a. Code review of the implementation

A second review, of the code itself rather than the design, was done before the first pull request. Its 13 findings
(2 high, 6 medium, 5 low), 2 further problems found while fixing them, the evidence, and the known limits are in
`code-review.md`. All are fixed. Decisions D-18 to D-20 come from it.

## 4. Open Items

1. ~~Confirm D-5 and D-8.~~ **Resolved:** both accepted by the owner.
2. ~~`requirements.md` out of step with the design.~~ **Resolved:** FR-4.2, FR-4.3, FR-5.1, FR-5.2 and FR-5.5 now describe per-shipment status and per-item returns.
3. ~~Undefined business rules.~~ **Resolved:** discount, delivery-charge and coupon rules are in `requirements.md` (D-9), return windows per category are decided (D-10), and the retention period is set (D-11). **Still open:** legal review of the retention periods, and review of the Hindi text by a Hindi speaker (D-14).
4. ~~Remaining risk from D-2 (Redis availability).~~ **Gone:** D-17 stores guest carts in PostgreSQL. New accepted limit: a guest who clears cookies or changes device loses the cart and the "my orders" list.
5. **Remaining risk from D-4:** the payment-in-transaction flow is a known time bomb. It is safe only while the gateway is a mock.
6. **Hindi search quality** is basic. Test with real Hindi and Hinglish queries early.
7. **Load test:** verify 100 concurrent users with 3x headroom, and a concurrent checkout test on a stock level of 1 to prove no overselling.
