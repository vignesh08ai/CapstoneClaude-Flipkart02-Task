# Implementation Plan

Derived from `architecture.md` (with decisions D-1 to D-8 from `design-review.md`) and `requirements.md`.

## Progress

| Task | Status | Notes |
|---|---|---|
| T01 | Done | Repo layout and CI. The CI workflow has not run on GitHub yet |
| T02 | Written, not run | `docker-compose.yml` exists; Docker is not installed |
| T03 | Done | Flyway, baseline migration, migration rules |
| T04 | Done | Error body, correlation id, idempotency-key handling, OpenAPI |
| T05 | Partial | Health and probes done; structured logs and metrics not done |
| T06 | Done | Next.js 16 app in `frontend/`: English and Hindi routes, INR formatting, API client, accessible layout shell, a11y lint rules and axe tests, CI job. Uses `next-intl` (D-16) |
| T07 | Done | `GET/POST/DELETE /api/v1/session`, `GuestSession` controller parameter with CSRF enforcement, hashed tokens, 30-day expiry with hourly renewal, nightly cleanup. Frontend `session.ts` client. Verified end to end through the frontend proxy. **Not yet rate limited** (T37) |
| T08, T16, T18 | Removed | Guest-only (D-17): no registration, login or registered cart |
| T09 | Done | Schema (V2), importer, and generated seed of 504 products. Import format is tab-separated (TSV), not CSV, so values can contain commas |
| T10 | Done | `GET /api/v1/products`. Search uses trigram matching, see D-15 |
| T11 | Done | `GET /api/v1/products/{id}` |
| T13 | Done | **Also the home page** (`/en` and `/hi`, decision D-44): links to the 7 categories and three sections of the same product cards (top rated, biggest deals, new arrivals) made from the existing search API with no backend change, rendered per request with the shop's answers reused for 5 minutes, and a plain message with the categories still shown when the backend is down. `/en/search` and `/hi/search`: server-rendered product cards (picture, price, M.R.P. and % off, rating, out-of-stock), filter panel (category, brand, price, rating) and sort as a GET form driven by the address, paging, empty state and plain error state. Hindi text pending review (D-14). Product titles link to the product page (T14). See D-22 |
| T14 | Done | `/en/products/{id}` and `/hi/products/{id}`: server-rendered images, title, brand, seller, specifications, price with M.R.P. and % off, stock state, return window or "Not returnable" (FR-5.3), and a variant chooser made of plain links (`?variant=ID`, works without JavaScript). Sold-out variants are marked; Add to cart is disabled for them with the reason (FR-1.6) and works for in-stock variants since T17. Unknown or invalid ids give the localised not-found page; a failing backend gives a plain error. **Pictures follow the variant** (FR-1.5 fully met): the API returns each picture with its `variantId` (null = shared), the seed gives variants of multi-colour products their own pictures, the page falls back to the shared ones (D-28, migration V5). The tab title is the product name (D-29). Hindi text pending review (D-14). See D-23 |
| T15, T15a | Done | The owner lifted the hold. Backend: package `com.storefront.pricing` with the pure `Pricing.price` (product discount, one shipment per seller, coupon shared by largest remainder, delivery Rs 40 free from Rs 500, never below zero), `CouponRules`, `CouponRepository`, `CouponSeedRunner`; `Discounts.percentOf` and `Discounts.allocate` in `common.money`; migration V6 (`coupon` table, `cart.coupon_id`); `GET /api/v1/cart` now returns the priced breakdown, `POST` and `DELETE /api/v1/cart/coupon` apply and remove a coupon; a coupon is re-checked on every read and change; applying is rate limited per client address; five sample coupons with the sample catalogue. Rounding and the other rules are D-30 to D-34. **Not done here:** the coupon `used_count` is raised at order placement (T23, D-32) |
| T17 | Done | Backend: migration V4 (`cart`, `cart_item`, removed with the session by cascade), `GET /api/v1/cart`, `POST /api/v1/cart/items`, `PATCH` and `DELETE /api/v1/cart/items/{variantId}`, `DELETE /api/v1/cart`. Stock and 10-per-line limits (refused, cart unchanged), 50 lines per cart, atomic add, per-session access. Frontend: `src/lib/cart.ts`, working Add to cart on the product page, `/en/cart` and `/hi/cart`, Cart link in the header. Limits 10 and 50 are guesses to be confirmed by the owner (D-24, D-25, D-26). Does not reserve stock |
| T19 | Done | `/en/cart` and `/hi/cart`: lines grouped by seller shipment, each with price, M.R.P. struck through (readable by screen readers) and % off; quantity change, remove, stock-limit and out-of-stock messages; a coupon box (apply, remove, plain reasons per refusal, announcements in the live region, notice when an applied coupon stops qualifying); each shipment's delivery charge or "Free delivery"; price details (M.R.P. total, discount, coupon, delivery, total to pay) through `formatPaise`. Empty, loading and error states; English and Hindi (Hindi pending review, D-14). The header Cart link shows the item count (FR-2.11, D-27); the cart tab has a title (D-29). See D-35 |
| T20, T21, T22, T23, T24 | Done | **Checkout and order placement (the whole of Phase 4 except the screen).** T20: migration V7 (`orders`, `sub_order`, `order_line`, `payment_attempt`, `sub_order_status_event`); the `return_request` table is left to T33. T21: package `inventory`, `InventoryService.deduct` (one conditional UPDATE per variant in ascending id order, all or nothing, only inside a transaction), `CHECK (available >= 0)`. T22: package `payment`, `PaymentGateway` interface, `MockPaymentGateway` with test tokens, `PaymentService` with the 3 s limit, authorise and capture, void on failure. T23: package `order`, `POST /api/v1/orders` and `GET /api/v1/orders/{id}`: one transaction that locks the cart, replays or refuses a repeated `Idempotency-Key`, prices the cart with the cart's own pricing run and compares with the total shown (`PRICE_CHANGED`), re-checks the coupon and raises its use with one conditional UPDATE, deducts stock (short lines named, cart lowered or emptied of them), takes the payment, splits into one sub-order per seller with lines that copy price, coupon share and return window, writes the `PLACED` event and empties the cart; random order numbers; rate limit 10 a minute per client address. T24: real concurrency tests (24 buyers racing for 5 units with opposite lock orders, 20 for the last unit, 12 for 3 coupon uses, an 8-way double submit, two tabs, failed payments under load), plus rollback and void when saving fails. Decisions D-36 to D-43. **Known gaps:** personal data is not encrypted at rest (D-42); the mock gateway answers at once, so the transaction-with-payment design is safe only for it (D-4, T44); a cancelled order does not give its coupon use back (T31 decides) |
| T25 | Done | `/en/checkout` and `/hi/checkout`: the server's priced cart per shipment, the guest form (name, phone, email, address with PIN check, labels, hints, inline messages, focus to the first wrong field), three payment choices with a clearly marked demonstration-result menu for card and UPI, one Idempotency-Key per attempt reused on retry, protection against double clicks, plain handling of price changed, short stock, a coupon that stopped qualifying, each payment failure, network errors and server-side field errors. `/en/orders/{id}/confirmation` and `/hi/...`: the order number, status, payment, delivery address, shipments with lines, return window and status history, price details; readable only in the browser that placed the order. A "Proceed to checkout" link in the cart. Decision D-45. Hindi text pending review (D-14). **Not seen in a real browser** (T38) |

All other tasks are not started. 452 backend and 495 frontend automated tests pass, plus 129 end-to-end smoke checks.

**Code review before the first pull request (see `code-review.md`):** 13 findings fixed, with coverage gates, a dependency
check and a smoke test added to CI. Parts of later tasks are already done as a result: from **T37** (rate limit on session
creation, API documentation off by default; since T23 also a limit on order placement and personal data kept out of logs; still to do: limits on search and order lookup, security headers, **encryption of personal data at rest**, retention job, audit log, ZAP scan) and from **T05** (health probes). T38 (colour contrast in a real browser)
and T35 (hosting) remain.

## 1. How to Read This Plan

- **Priority:** **P0** = needed for the core buy flow (search, cart, checkout, tracking). **P1** = required by the requirements but not on the critical buy path (cancel/return, Hindi, hardening). **P2** = polish and later.
- **Size:** S = up to 1 day, M = 2 to 4 days, L = 5 days or more, for one developer.
- **Depends on:** tasks that must finish first. Tasks are listed in dependency order, so a task never depends on one below it.
- **Blocked:** a task that cannot start until something else finishes. Section 4 lists every blocker, including ones outside the code.
- Requirement IDs refer to `requirements.md`.

## 2. Task List

### Phase 0: Foundation

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T01 | Repository layout (backend, frontend, infra), build tooling, CI pipeline running build and tests | P0 | M | none | none |
| T02 | Local environment: Docker Compose with PostgreSQL (Redis is not used in the first release, D-17) | P0 | S | T01 | none |
| T03 | Database migration framework (Flyway), backward-compatible migration rule, ShedLock table. Needs no Docker: tests run on an embedded PostgreSQL | P0 | S | T01 | NFR-3 |
| T04 | API conventions: OpenAPI spec, error format (`code`, `message`, `correlationId`, optional `fieldErrors`), correlation IDs, request validation, idempotency-key filter | P0 | M | T01 | NFR-9, FR-3.6 |
| T05 | Observability baseline: structured logs without PII, health endpoints, metrics | P1 | S | T01 | NFR-3, NFR-8 |
| T06 | Frontend skeleton: Next.js, i18n (en, hi), `en-IN` money formatting, a11y lint and axe tests in CI, responsive layout shell | P0 | M | T01 | NFR-5, 6, 7 |

### Phase 1: Guest sessions (no login, D-17)

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T07 | Guest sessions in PostgreSQL: random 256-bit token stored as a hash, httpOnly Secure SameSite cookie, created only when first needed, 30-day inactivity expiry with a cleanup job, CSRF protection | P0 | M | T04 | FR-2.3, NFR-8a |
| ~~T08~~ | ~~Optional registration and login~~ **Removed (D-17):** guests only | n/a | n/a | n/a | n/a |

### Phase 2: Catalogue and search

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T09 | Catalogue schema: category, brand, seller, product, variant, inventory, `PRODUCT_TRANSLATION`; seed script (about 500 products, 7 categories, 5+ sellers, ratings, placeholder images, machine-translated Hindi) and CSV import | P0 | L | T03 | FR-1.x |
| T10 | Search and filter API: keyword, category, price, brand, rating, sort, pagination, empty state; `pg_trgm` substring matching (D-15) | P0 | L | T09, T04 | FR-1.1 to 1.3, NFR-1 |
| T11 | Product detail API: images, price, stock, variants, specs, seller; variant-specific price and stock | P0 | M | T09, T04 | FR-1.4 to 1.6 |
| T12 | Optional: Redis cache for hot catalogue queries (short TTL). Adds Redis to Docker Compose and hosting only if load tests show a need | P2 | S | T10 | NFR-1 |
| T13 | Frontend: search box, filter panel, results list, empty state, and the home page's category links and product sections | P0 | L | T10, T06 | FR-1.1 to 1.3 |
| T14 | Frontend: product detail page, variant selector, stock state | P0 | M | T11, T06 | FR-1.4 to 1.6 |

### Phase 3: Cart and pricing

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T15 | Pricing calculation: product discount (MRP vs price), delivery ₹40 per shipment free at ₹500 or more, integer paise rounding, COD with no fee | P0 | M | T09 | FR-2.2, 2.5, 2.9, 2.10 |
| T15a | Coupons: table, validation (window, minimum value, usage limit), apply and remove, one per cart, proportional sharing across lines | P1 | M | T15 | FR-2.6 to 2.8 |
| ~~T16~~ | ~~Registered-user cart~~ **Removed (D-17)** | n/a | n/a | n/a | n/a |
| T17 | Guest cart API in PostgreSQL, owned by the guest session: add, update, remove, stock limit, 30-day expiry with the session. Price totals come from T15 and T15a | P0 | M | T07, T09 | FR-2.1 to 2.4 |
| ~~T18~~ | ~~Guest-to-user cart merge~~ **Removed (D-17)** | n/a | n/a | n/a | n/a |
| T19 | Frontend cart: line editing, % off display, coupon entry and removal, per-shipment delivery charge, live totals, stock-limit messages | P0 | M | T17, T15a, T06 | FR-2.x |

### Phase 4: Checkout and orders (critical path)

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T20 | Order schema: order, sub-order, order line (with copied return window), payment attempts, status events, return request | P0 | M | T09 | FR-3.x, FR-4.x |
| T21 | Inventory module: conditional `UPDATE ... WHERE available >= n`, ordered by variant id, `CHECK (available >= 0)` | P0 | M | T09 | FR-3.3, NFR-2 |
| T22 | Mock payment adapter: `authorize`, `capture`, `void`, `refund` for UPI, card, COD; configurable failures and delays; 3 s timeout | P0 | M | T04 | FR-3.2, 3.5 |
| T23 | `placeOrder`: idempotency with request hash, price, coupon and stock re-validation, split into sub-orders per seller, deduct stock, increment coupon usage, authorize, commit, void on commit failure | P0 | L | T20, T21, T22, T15, T15a, T07 | FR-3.3 to 3.7 |
| T24 | Concurrency test: many parallel buyers for stock of 1; failure paths roll back stock | P0 | M | T23 | NFR-2 |
| T25 | Frontend checkout: address form with PIN validation, payment choice, price-changed and out-of-stock handling, confirmation page | P0 | L | T23, T19, T06 | FR-3.1, 3.2, 3.7 |

### Phase 5: Order tracking

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T26 | Sub-order state machine with optimistic locking on `version`, allowed transitions, status event history | P0 | M | T20 | FR-4.2, 4.3 |
| T27 | Internal status-event endpoint with service credential, not publicly routable | P0 | S | T26, T04 | FR-4.4, NFR-8 |
| T28 | Status simulator under ShedLock | P1 | M | T26, T03 | FR-4.4 |
| T29 | "My orders" API (orders placed from this guest session) and guest lookup (order ID plus phone/email, generic not-found, rate limited); derived order status | P0 | M | T26, T07 | FR-4.1 |
| T30 | Frontend: order history, per-shipment timeline, polling every 30 s or less | P0 | M | T29, T06 | FR-4.1, 4.2, 4.4 |

### Phase 6: Cancellation and returns

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T31 | Cancel sub-order: optimistic lock, restore stock in the same transaction, refund if prepaid | P1 | M | T26, T21, T22 | FR-5.1 |
| T32 | Return window configuration per category (admin-free: data load or config file) | P1 | S | T09 | FR-5.2 |
| T33 | Return request per order line: window check against copied value, return state machine, refund on Received | P1 | L | T26, T22, T32 | FR-5.2 to 5.5 |
| T34 | Frontend: cancel button, return form, ineligible message with the window shown, return status in timeline | P1 | M | T31, T33, T30 | FR-5.x |

### Phase 7: Hardening, infrastructure and release

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T35 | Infrastructure as code: containers, load balancer (2+ instances across zones), Multi-AZ PostgreSQL, CDN and object storage | P1 | L | T01 | NFR-3, 4 |
| T36 | Backups with point-in-time recovery and a **restore drill** proving RPO <= 5 min and RTO <= 1 h | P1 | M | T35 | NFR-4 |
| T37 | Security pass: rate limits on search, lookup and session creation, security headers, PII kept out of logs, encryption at rest, secrets manager, retention job, audit log, dependency scan in CI, OWASP ZAP scan | P1 | L | T29, T35 | NFR-8 to 8d |
| T38 | Accessibility audit (automated and manual) against WCAG 2.1 AA | P1 | M | T25, T30, T34 | NFR-5 |
| T39 | Hindi content and search check with real Hindi and Hinglish queries | P1 | M | T10, T13 | NFR-7 |
| T40 | Load test: 100 concurrent users at 3x headroom; search p95 < 1 s, page load < 3 s | P1 | M | T25, T30, T35 | NFR-1 |
| T41 | End-to-end tests of the three journeys (guest buys, guest cancels and returns, concurrent last item) | P1 | L | T25, T30, T34 | all |
| T42 | Failover test: kill an app instance and the database primary; confirm behaviour matches `architecture.md` | P1 | M | T35, T41 | NFR-3 |
| T43 | Release readiness: runbook, rollout, rollback, monitoring alerts | P1 | S | T36, T40, T42 | NFR-3 |

### Phase 8: Deferred (not needed for the mock-payment release)

| ID | Task | Pri | Size | Depends on | Reqs |
|---|---|---|---|---|---|
| T44 | Redesign checkout for a real payment gateway (decision D-4): reserve stock with expiry, take payment outside the DB transaction, confirm on success, job to release expired reservations, webhook handling and reconciliation | P2 | L | T23, T24 | NFR-2 |

T44 is **blocked** until the owner decides to integrate a real gateway (B-7 in section 4.2). It must finish before any real-gateway work starts.

## 3. Critical Path and Parallel Work

**Critical path (longest dependency chain to a working buy flow):**
T01 → T03 → T09 → T20 → T23 → T25 → T41

Everything else can run beside this chain:

| Track | Tasks | Can start when |
|---|---|---|
| A. Backend core (all done) | T01, T03, T04, T09, T20, T21, T22, T23, T24 | immediately |
| B. Catalogue | T10, T11, T13, T14 | T09 done (backend) and T06 done (frontend) |
| C. Cart | T15, T15a, T17, T19 (all done) | T09 and T07 done |
| D. Tracking | T26, T27, T28, T29, T30 | T20 done |
| E. Returns | T31, T32, T33, T34 | T26 and T22 done |
| F. Infrastructure | T35, T36 | T01 done, so it can run **in parallel from week one** |
| G. Frontend foundation | T06 | T01 done |

Suggested milestones:

1. **M1 Browse:** T01 to T04, T06, T09 to T11, T13, T14.
2. **M2 Buy:** T07, T15 to T25 (T16 and T18 removed). **Reached:** every task of it is done, so a guest can search, fill a cart, apply a coupon, check out and see the confirmation (tested end to end through the real API; the pages were not seen in a real browser).
3. **M3 Track:** T26 to T30.
4. **M4 Cancel and return:** T31 to T34.
5. **M5 Release candidate:** T35 to T43.

## 4. Blocked Tasks

### 4.1 Blocked by another task finishing

| Task | Cannot start until | Why |
|---|---|---|
| T10, T11 | T09 | Need the catalogue tables and seed data |
| T17 | T07 | Guest carts belong to the guest session |
| T23 | T20, T21, T22, T15, T07 | Placing an order uses the order schema, stock deduction, payment adapter, pricing and session |
| T24 | T23 | Tests the order flow |
| T25 | T23, T19 | Checkout screen needs the order API and the cart |
| T26, T29 | T20 | Need the order and sub-order tables |
| T28 | T26, T03 | Simulator uses the state machine and the lock table |
| T31 | T26, T21, T22 | Cancel uses the state machine, restores stock and issues refunds |
| T33 | T26, T22, T32 | Return flow needs state machine, refunds and window configuration |
| T36 | T35 | Backups run on the provisioned database |
| T38 to T42 | their UI and infra dependencies in section 2 | Audits and tests need the finished features and environment |
| T43 | T36, T40, T42 | Release needs proof of recovery, load and failover |

### 4.2 Blocked by something outside the code (needs a business or owner answer)

| ID | Blocker | Blocks | What happens meanwhile |
|---|---|---|---|
| ~~B-1~~ | ~~Discount and delivery-charge rules~~ **Resolved:** defined in `requirements.md` FR-2.5 to 2.10. The three small rounding and refund assumptions are adopted; rounding is built (D-30), the refund assumption waits for T31 and T33, and a few conservative choices need your confirmation (D-30 to D-33) | none | none |
| ~~B-2~~ | **Resolved (D-10):** return window table in `requirements.md`; 0 days means not returnable | none | T32 loads the table |
| ~~B-3~~ | **Resolved (D-11):** 7 years for order records, anonymise PII after 3 years. **Legal review still needed before release** | T37, release | T37 builds the job with these values |
| ~~B-4~~ | **Resolved (D-14):** human-translated UI, machine-translated seed text. **Needs a Hindi speaker to translate the UI and sample the seed text** | T06 strings, T39 | English fallback until then |
| ~~B-5~~ | **Decided (D-12):** AWS ap-south-1. **An AWS account with deploy access still has to be provided** | T35, T36, T42 | Local Docker Compose is enough for T01 to T34 |
| ~~B-6~~ | **Resolved (D-13):** generated seed of about 500 products, 7 categories, 5+ sellers; T09 also builds a CSV import | none | none |
| B-7 | **Decision to adopt a real payment gateway** (not made; payments are mocked) | T44 and any real-gateway integration | Nothing; the mock release does not need it |

### 4.3 Items that look parallel but are not

- **T25 (checkout UI) cannot be finished before T23**, even with a mocked API, because price-changed and stock-conflict responses must match the real contract.
- **T40 (load test) needs T35.** Results from a laptop do not prove the deployed target.
- **T31 and T33 both change stock and payments**, so they should not be built by two people at the same time without agreeing on the shared refund code in T22 first.

## 5. Risks to the Plan

| Risk | Effect | Mitigation |
|---|---|---|
| B-1 or B-2 arrive late | Totals and return behaviour are wrong at release | Ask the business now; placeholders keep work moving |
| T23 is the largest and most coupled task | Delay stalls the critical path | Build it first among Phase 4 tasks; keep T21 and T22 independently testable |
| Coupon use counted only at order placement (D-32) | Two carts can hold the last use of a coupon; the second order must be refused when T23 re-validates | **Built:** T23 raises `used_count` with one conditional UPDATE in the order transaction and re-runs `CouponRules.check`; a test races 12 orders for 3 uses and exactly 3 succeed |
| Payment inside the transaction (D-4) | Must be redesigned before a real gateway | Built as designed for the mock only (T23); tracked as T44, which must finish before any real-gateway work. The mock answers at once, so a late authorisation after a timeout is not exercised |
| Personal data stored unencrypted (D-42) | NFR-8c is only partly met | Never logged (built, tested); encrypted storage (T35), the retention job and any column encryption (T37) before release; the owner decides if column encryption is required |
| Hindi search quality | NFR-7 may fall short | T39 checks early; keep the search behind an interface |

## 6. Suggested Order for the First Two Weeks

1. T01, then T02, T03, T04, T06 in parallel.
2. T09, with T35 started by a second person.
3. T20, T21, T22 in parallel while T10, T11 and T07 proceed.
4. Ask the business for B-1, B-2, B-3 and B-5 during this period.
