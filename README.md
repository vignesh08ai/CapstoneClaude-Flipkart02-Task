# Storefront

Customer-facing e-commerce platform: catalogue and search, cart and checkout, order tracking, cancellations and returns.

## Documents

| File | Purpose |
|---|---|
| `requirements.md` | Functional and non-functional requirements |
| `architecture.md` | High-level design: components, data model, flows |
| `design-review.md` | Design review findings and agreed decisions (D-1 to D-45) |
| `code-review.md` | Code review before the first pull request: findings, fixes and evidence |
| `impl-plan.md` | Dependency-ordered task list (T01 to T44) and progress |
| `verification-report.md` | Result of the last full verification run: test and coverage numbers, document checks, and where each requirement stands |

## Layout

| Path | Contents |
|---|---|
| `backend/` | Spring Boot 4 / Java 21 modular monolith (Maven) |
| `frontend/` | Next.js 16 / React 19 / TypeScript web app, English and Hindi (npm) |
| `verify/` | The verification suite: runs every test and quality check, and checks the documents |
| `docker-compose.yml` | Local PostgreSQL for running the app by hand (the tests need no Docker) |
| `.github/workflows/ci.yml` | CI: backend and frontend jobs, with coverage gates and a dependency vulnerability check |
| `.github/dependabot.yml` | Weekly dependency update pull requests for Maven, npm and GitHub Actions |

## Backend

Requires Java 21. No Maven or Docker needed to build and test; the wrapper downloads Maven.

```bash
cd backend
./mvnw verify          # Windows: mvnw.cmd verify
```

`verify` runs every test and then a **coverage gate**: the build fails if line coverage drops below 95% or branch
coverage below 84% (limits in `pom.xml`; raise them as coverage improves, never lower them to pass). The report is
`backend/target/site/jacoco/index.html`.

Integration tests (`*IT`) start a real PostgreSQL inside the test JVM, so they run without Docker.

To try the application without Docker or any database install, run it on a throwaway embedded PostgreSQL
(data is lost when it stops):

```bash
STOREFRONT_SEED_ENABLED=true ./mvnw spring-boot:test-run     # Windows PowerShell: $env:STOREFRONT_SEED_ENABLED="true"; ./mvnw.cmd spring-boot:test-run
```

Then start the frontend (`npm run dev` in `frontend/`) and open <http://localhost:3000>. Over plain HTTP some browsers
refuse `Secure` cookies; if the session does not stick, also set `STOREFRONT_SESSION_SECURE_COOKIE=false` for the backend.

With a real PostgreSQL (for example `docker compose up -d`): `./mvnw spring-boot:run`.

### Settings (environment variables)

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | local development values (match `docker-compose.yml`) | Database connection. **Always set real values in production** |
| `STOREFRONT_SEED_ENABLED` | `false` | Load the generated sample catalogue on startup (skipped if products already exist) |
| `STOREFRONT_SEED_LOCATION` | `classpath:seed/` | Folder with a real catalogue to load instead (`file:///path/to/folder/`) |
| `STOREFRONT_API_DOCS_ENABLED` | `false` | Publish `/v3/api-docs` and `/swagger-ui.html`. Off by default so production does not publish a map of the API |
| `STOREFRONT_SESSION_SECURE_COOKIE` | `true` | Set `false` only for local development over plain HTTP |

Rate limits are under `storefront.rate-limit.*` (new guest sessions per client address per minute, default 20), and the same section limits coupon attempts (default 10 a minute) and order placement attempts (default 10 a minute). The mock payment time limit is `storefront.payment.timeout` (default 3 s).
The client address is read from `X-Forwarded-For`, but only when the request comes from a trusted proxy (loopback and
private ranges); **never expose the backend directly to the internet**, always put the frontend or a load balancer in front.
Each server keeps its own count, so with several instances the effective limit is multiplied.

Always available: `/actuator/health` (and `/actuator/health/liveness`, `/readiness`).

## Frontend

Requires Node 22 or newer.

```bash
cd frontend
npm ci
npm run dev             # http://localhost:3000 (redirects to /en)
npm run lint            # includes accessibility rules
npm run typecheck
npm test                # unit tests plus automated accessibility (axe) checks in English and Hindi
npm run test:coverage   # the same, plus a coverage gate (lines 97%, branches 92%)
npm run build
npm run smoke           # after a build: starts the real app and checks redirects, <html lang>, 404s, escaping and the /api proxy
```

- Every URL starts with a language: `/en/...` or `/hi/...`. Text lives in `frontend/messages/en.json` and `hi.json`;
  a test fails if the two files differ in keys or if a Hindi entry is still English.
- Use `Link`, `usePathname` and `useRouter` from `@/i18n/navigation`, not from `next/*`, so links keep the language.
  Switching language keeps the current page and its query string.
- Search results (`src/app/[locale]/search/`, task T13) are rendered on the server from `GET /api/v1/products`. Filters and sorting are a plain GET form; the address carries them: `q`, `category` (repeatable), `brand` (repeatable id), `minPrice` and `maxPrice` (whole rupees), `minRating` (1 to 4), `sort`, `page` (from 1). Unknown or invalid values are ignored. Each product title links to its page.
- Product page (`src/app/[locale]/products/[id]/`, task T14) is rendered on the server from `GET /api/v1/products/{id}`: images, brand, seller, specifications, price with M.R.P. and % off, stock, and the return window ("Not returnable" for a 0-day window). Variants are plain links (`?variant=ID`), so choosing one works without JavaScript; an unknown variant shows the default. An id that is not a positive whole number, or that does not exist, gives the localised 404. **Add to cart** is a button that works in the browser (see the guest cart below); it is disabled, with the reason, for a sold-out variant. Pictures follow the chosen variant: each picture carries a `variantId` (`null` = shared), the page shows the variant's own and falls back to the shared ones (D-28). The tab title is the product name (D-29).
- Cart page (`src/app/[locale]/cart/`, tasks T17 and T19) is rendered in the browser, not on the server, because the cart belongs to the visitor's session. It needs JavaScript. Lines are grouped by seller shipment; each line shows its price, the M.R.P. struck through (screen readers hear "M.R.P.") and "% off", quantity change, remove and stock-limit messages. Each shipment shows its delivery charge or "Free delivery"; a coupon box applies and removes a coupon with a plain reason for every refusal; the price details show M.R.P. total, discount, coupon, delivery and total to pay. All amounts come from the server in paise and go through `formatPaise`: the page never adds money itself (D-35). Client code is `src/lib/cart.ts` (`getCart`, `addToCart`, `setCartQuantity`, `removeCartItem`, `applyCoupon`, `removeCoupon`). The header's Cart link shows the number of items, the sum of quantities (`CartLink`, decision D-27): it is read in the browser, only for a visitor who has a session, and updated by every add, change and remove, so the pages stay shared and cached. The cart page's tab title is "Your cart" (D-29).
- Home page (`src/app/[locale]/page.tsx`, decision D-44): links to the 7 categories and three sections of the same product cards as the search page: **Top rated**, **Biggest deals** (the 8 products with the highest percentage off among the 50 best rated, because the API has no discount sort) and **New arrivals**, from `GET /api/v1/products` (`sort=rating`, `sort=newest`, in stock only). It is rendered when a visitor asks, so `next build` never needs the backend; Next.js keeps each answer for 5 minutes (an empty answer is always asked again live), so prices and stock on the home cards can be 5 minutes old (the product page and the cart are live). If the backend cannot be reached the page still renders, with the categories and a plain message with a retry link.
- Checkout (`src/app/[locale]/checkout/`, task T25, decision D-45) is rendered in the browser, like the cart. It shows the priced cart per seller shipment and the guest form (name, phone, email, address with a six-digit PIN code not starting with 0; no saved address book), three payment choices (UPI, card, cash on delivery) and **Place order**. Inline messages sit next to each wrong field. For card and UPI a clearly marked "demonstration payment result" menu picks the mock outcome (see the test tokens below); no card number or UPI id is ever asked for. One `Idempotency-Key` belongs to one attempt and is reused when the same attempt is retried, and a second click while an order is being placed does nothing. A changed price, short stock, a coupon that stopped qualifying, a failed payment, a network error and server-side field errors each have their own plain message in English and Hindi. The cart page has a "Proceed to checkout" link. Client code is `src/lib/orders.ts` (`placeOrder`, `getOrder`, `checkField`, `classifyFailure`).
- Order confirmation (`src/app/[locale]/orders/[id]/confirmation/`): the order number, status, payment, delivery address, each shipment with its lines, return window ("Not returnable" for 0 days) and status history, and the price details. It reads `GET /api/v1/orders/{id}` in the browser with the visitor's own session: **another browser, or a number that does not exist, sees "We could not find this order"**.
- Money: `formatPaise(129900)` gives `₹1,299`, with Indian digit grouping (`src/lib/money.ts`).
- API calls: `apiGet` and `apiSend` in `src/lib/api.ts`. The browser calls `/api/*` on its own origin and the proxy in
  `src/proxy.ts` forwards it to the backend, so there is no CORS and the session cookie works.
  **`BACKEND_URL` (default `http://localhost:8080`) is read when the server starts**, so one build runs in every environment.
- The accessibility scan in unit tests checks structure (labels, landmarks, headings, language) but **cannot check colour
  contrast**; that needs a real browser (task T38).
- The Hindi interface text is a first draft by the implementer and needs review by a Hindi speaker (D-14).

## Catalogue API (tasks T09 to T11)

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/products` | Search and filter. Parameters: `q`, `category` (repeatable slug), `brand` (repeatable id), `minPricePaise`, `maxPricePaise`, `minRating`, `inStock`, `sort` (`relevance`, `price_asc`, `price_desc`, `rating`, `newest`), `lang` (`en`, `hi`), `page` (from 0), `size` (1 to 50). Returns items, paging and facet counts |
| `GET /api/v1/products/{id}?lang=hi` | Product page: images (each with `variantId`, `null` when shared by all variants), specs, seller, variants with price, discount and stock state |

Prices are integer paise. Exact stock is never returned; variants carry `inStock` and `lowStock`. An unsupported `lang`
is rejected with 400 on both endpoints.

### Seed data and importing a catalogue

About 500 fictional products (504 products, 2,490 variants, 504 Hindi translations) are in `backend/src/main/resources/seed/`.
Variants of products sold in more than one colour (1,597 of them) have two pictures of their own in the optional `images` column of `variants.tsv`; the other variants show the product's pictures.
To regenerate the files, run `java tools/GenerateSeed.java` from `backend/`; the output is deterministic.
Hindi text is machine-generated and needs review by a Hindi speaker (decision D-14).

To load a real catalogue, write `products.tsv`, `variants.tsv` and optionally `translations.tsv` (tab-separated; the
required columns are listed in the header comment of `CatalogueImporter`) into a folder and set
`STOREFRONT_SEED_ENABLED=true` and `STOREFRONT_SEED_LOCATION=file:///path/to/folder/`.

- `variants.tsv` may have an optional `images` column (addresses separated by `|`, at most 10): pictures shown only when that variant is chosen. A variant without any shows the product's own pictures.
- Files saved by Excel or Notepad (UTF-8 with a byte-order mark) are accepted.
- Every row is checked before anything is saved. If anything is wrong, **nothing is imported** and the error lists every
  problem with its file, line and column, for example
  `products.tsv line 3: column 'rating': must be a number between 0 and 5 but was 'four'`.
- Re-importing updates products and prices and never resets stock.
- A SKU belongs to one product for good: reusing a SKU that exists under another product is rejected, because moving it
  would silently remove a variant from that product.

## Guest session (task T07)

There are no accounts (decision D-17). A visitor gets a session when they first need one.

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/session` | Is there a session? Returns the CSRF token if so. Never creates one. Clears a stale cookie |
| `POST /api/v1/session` | Start a session (sets the cookie), or return the existing one. Rate limited (429 with `Retry-After`) |
| `DELETE /api/v1/session` | End the session and forget this browser. Needs `X-CSRF-Token` |

- The cookie (`__Host-sid`) is HttpOnly, Secure and SameSite=Lax, and lasts 30 days from the last visit: whenever a visit
  renews the session, the cookie is sent again so the browser keeps it as long as the server does. The server stores only a
  hash of its value.
- A controller method that takes a `GuestSession` parameter is protected: no valid cookie gives 401 `SESSION_REQUIRED`
  (with a `WWW-Authenticate` header); any method other than GET, HEAD or OPTIONS also needs the `X-CSRF-Token` header,
  otherwise 403 `CSRF_INVALID`.
- In the frontend use `sendWithSession(...)` from `src/lib/session.ts`. It starts the session on demand, sends the CSRF
  token, and retries once if the session has expired. It refuses to run during server rendering, because its cached token
  would be shared between visitors.

## Guest cart (task T17)

The cart belongs to the guest session (decision D-17) and is removed with it. Every call needs the session cookie (401
`SESSION_REQUIRED` otherwise); calls that change data also need `X-CSRF-Token` (403 `CSRF_INVALID`). Add `?lang=hi` for Hindi titles.

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/cart` | The cart with its **priced breakdown**, all in paise and calculated again on every call: `items` (unit price, M.R.P., `percentOff`, quantity, `linePricePaise`, `couponSharePaise`, `maxQuantity`, `stockIssue` when stock has fallen), `shipments` (one per seller: items value, coupon share, `deliveryChargePaise`, `freeDelivery`, total), `coupon` (when one is on the cart: `applied`, `discountPaise`, and a `problem` when it no longer qualifies) and `totals` (M.R.P. total, items value, product discount, coupon discount, delivery, grand total) |
| `POST /api/v1/cart/items` | Body `{"variantId": 5, "quantity": 2}`. Adds, or increases the quantity of the line if the variant is already there. Not idempotent |
| `PATCH /api/v1/cart/items/{variantId}` | Body `{"quantity": 3}`. Sets the quantity (safe to repeat). 404 `CART_ITEM_NOT_FOUND` if the line is not in the cart |
| `DELETE /api/v1/cart/items/{variantId}` | Removes the line. Succeeds if it was already gone. Returns the cart |
| `POST /api/v1/cart/coupon` | Body `{"code": "SAVE10"}`. Applies a coupon (case-insensitive; one per cart, a new one replaces the old) and returns the priced cart. Rate limited per client address (429 `RATE_LIMITED`) |
| `DELETE /api/v1/cart/coupon` | Removes the coupon. Succeeds if there is none. Returns the cart |
| `DELETE /api/v1/cart` | Empties the cart, and its coupon (204) |

- Refusals leave the cart unchanged (D-25): 409 `OUT_OF_STOCK` (FR-1.6), 409 `INSUFFICIENT_STOCK` ("Only N in stock"), 422 `QUANTITY_LIMIT_EXCEEDED`
  (at most 10 of one variant) and 422 `CART_FULL` (at most 50 variants); unknown variant is 404 `VARIANT_NOT_FOUND`. The 10 and 50 are
  guesses the owner should confirm (D-24).
- **Pricing (T15, T15a; D-30 to D-34).** Integer paise only, no floating point. Each line costs selling price x quantity and shows
  how far it is below the M.R.P. (`percentOff`). Delivery is Rs 40 **per seller shipment**, free when that shipment's value after
  its coupon share is Rs 500 or more (exactly 50,000 paise is free, 49,999 is charged); Cash on Delivery adds no fee. A
  coupon is a percentage (with an optional cap) or a flat amount, never more than the items value, so no total goes below zero; it is shared across
  lines in proportion to their value, with the leftover paise going to the lines with the largest remainders, so the shares add up exactly. A coupon
  never reduces the delivery charge. The coupon is checked again on **every** read and change: if it expires, is used up or the cart falls below
  its minimum order value, the cart shows it as `applied: false` with the reason and takes nothing off.
- **Refusing a coupon** leaves the cart unchanged: 404 `COUPON_NOT_FOUND`; 422 `COUPON_NOT_YET_VALID`, `COUPON_EXPIRED`,
  `COUPON_USAGE_LIMIT_REACHED`, `COUPON_MIN_ORDER_NOT_MET` (items value after product discounts, before delivery) or `CART_EMPTY`; 400 for a blank or over-long code.
  Applying never changes the coupon's usage count: that is raised only when an order is placed (T23, D-32).
- **Rate limit:** 10 coupon attempts a minute per client address by default (`storefront.rate-limit.coupon-apply-per-minute`), whether the code was right or not (D-33).
- **Sample coupons** are added when `STOREFRONT_SEED_ENABLED=true` (the same switch as the sample catalogue). They are **sample data**, always the same, and must not be enabled in production:

  | Code | What it does | Try it to see |
  |---|---|---|
  | `SAVE10` | 10% off the items value, at most Rs 150 off, no minimum | a valid percent coupon with a cap (a cart over Rs 1,500 hits the cap) |
  | `FLAT100` | Rs 100 off, for items worth Rs 999 or more | a valid flat coupon; below Rs 999 it says the minimum is not met |
  | `OLDDEAL` | expired in 2025 | "This coupon has expired." |
  | `SOON50` | valid only in 2099 | "not valid yet" |
  | `USEDUP` | usage limit 100, already used 100 times | "used the maximum number of times" |

- Exact stock is never returned (as for products); `maxQuantity` is the smaller of stock and 10. The cart does not reserve stock.
- A fractional quantity such as 1.5 is rejected with 400, not rounded.
- The cart expires with the session: 30 days after the last visit, removed by the nightly session cleanup.

## Checkout and orders (tasks T20 to T25)

An order is placed from the guest's cart and belongs to the guest session that placed it (decision D-17). Both calls need the
session cookie (401 `SESSION_REQUIRED` otherwise); placing also needs `X-CSRF-Token` (403 `CSRF_INVALID`). Add `?lang=hi` to keep Hindi titles on the order.

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/orders` | Places the order. Needs the `Idempotency-Key` header (16 to 64 letters, digits, `-` or `_`) and the body below. `201` with the order the first time; `200` with the **same** order when the same key and the same request come again; `409 IDEMPOTENCY_KEY_REUSED` when the same key comes with a different request. Rate limited per client address (429 `RATE_LIMITED` with `Retry-After`) |
| `GET /api/v1/orders/{id}` | One order of this session: delivery details, shipments with their lines and status history, totals. `404 ORDER_NOT_FOUND` for an unknown order **and** for another session's order, with the same body, so order numbers cannot be probed |

Body of `POST /api/v1/orders`:

```json
{
  "expectedTotalPaise": 293700,
  "contact": { "name": "Asha Verma", "phone": "9876543210", "email": "asha@example.in" },
  "address": { "line1": "12 MG Road", "line2": "Flat 4B", "landmark": "Near the post office", "city": "Pune", "state": "Maharashtra", "pin": "411001" },
  "payment": { "method": "CARD", "token": "tok_success" }
}
```

- `expectedTotalPaise` is the total the customer was shown. If the real total is different nothing is ordered: `409 PRICE_CHANGED` with `details.currentTotalPaise`.
- Phone: ten digits starting with 6, 7, 8 or 9. PIN code: six digits, the first not 0. Email needs a dot in the domain. Text may not contain control characters. Every wrong field is named in `fieldErrors` by its path, for example `address.pin`, and its value is not echoed. `line2`, `landmark` and `token` are optional.
- Order of work, all in **one transaction**: lock the cart; replay or refuse a repeated key; empty cart (422 `CART_EMPTY`); coupon check (422 `COUPON_*`, nothing changed); price check (409 `PRICE_CHANGED`); use up one coupon use with one conditional UPDATE; deduct stock. Then take the payment; write the order, one shipment per seller, the lines and the `PLACED` event; empty the cart. **Any failure leaves no order, the stock as it was and the coupon use unchanged.**
- **Not enough stock:** `409 INSUFFICIENT_STOCK`. The message names every short item, `details.lines` lists each (`variantId`, `title`, `requested`, `available`, `action`), and the cart is adjusted: a line is lowered to what is left, or removed when nothing is left (D-39). Nothing is ordered or charged.
- **Payment failed** (`402`): `PAYMENT_DECLINED`, `PAYMENT_INSUFFICIENT_FUNDS` or `PAYMENT_TIMEOUT`. The order is not placed and the customer is not charged; retry with the same key or choose another method.
- An order number looks like `SF-7K3Q-9XM2-4TBD`: random, not sequential (D-36). Each line copies its price, M.R.P., coupon share and the category's **return window in days** (0 = not returnable) when the order is placed, so later changes never alter it (FR-5.2).
- Delivery is Rs 40 per seller shipment, free from Rs 500 after discounts, exactly as in the cart: the order is priced by the same function (D-40).

**Mock payment test tokens (D-38).** Payments are simulated. There is no card number, expiry, CVV or UPI id anywhere: a card or UPI payment carries a token that chooses the outcome, and a card number sent as a token is refused with 400. Cash on delivery takes no token (sending one is a 400) and is recorded as pending payment with no fee.

| `payment.token` | Result |
|---|---|
| none, or `tok_success` | The payment succeeds (`payment.state` `CAPTURED`) |
| `tok_declined` | `402 PAYMENT_DECLINED` |
| `tok_insufficient_funds` | `402 PAYMENT_INSUFFICIENT_FUNDS` |
| `tok_timeout` | `402 PAYMENT_TIMEOUT`, answered at once |
| `tok_slow` | The gateway really answers after 4 s; the 3 s limit cuts it off: `402 PAYMENT_TIMEOUT` |
| any other value | `402 PAYMENT_DECLINED` (an unknown token is never treated as good) |

**Personal data.** Name, phone, email and address are never written to the logs. They are **not encrypted at rest yet** (D-42): they are plain database columns until the managed database's encrypted storage and the retention job exist (T35, T37), so NFR-8c is only partly met.

## Verification suite

One command runs everything: the backend and frontend tests, the coverage gates, the end-to-end smoke test, the
dependency vulnerability checks, and a set of checks on the documents themselves.

```bash
cd verify
npm install                      # once
node run-all.mjs                 # everything; takes a few minutes
node run-all.mjs --publish       # the same, and copy the report to verification-report.md
node run-all.mjs --only=docs     # only the document checks (seconds); other groups: backend, frontend, deps
```

The document checks treat the documents like code (`verify/docs/`):

- **Structure:** one title, the expected sections, well-formed tables, balanced code blocks, no leftover placeholders.
- **References:** every task, decision, requirement, file and link a document mentions really exists.
- **Consistency:** the plan really is in dependency order (no cycles, nothing depends on a removed task, the critical path is a real chain), and no text contradicts a later decision.
- **Traceability:** every requirement is listed by a task and addressed in the architecture.
- **Facts:** numbers and claims agree with the code and configuration: return windows against the database, seed counts, coverage limits, session lifetime, rate limit, endpoints, environment variables, npm commands, the error body.
- **Diagrams** are parsed with Mermaid's own grammar, **Markdown style** and **spelling** are linted, and every tracked file is checked for damaged text (invalid UTF-8, garbled Hindi or arrows).

`node docs/selftest.mjs` proves these checks can fail: it damages a copy of the documents in about 40 ways and
confirms the right check notices each one. Requirements for features that are not built yet have no tests, and
the report says so instead of hiding it. The Maven vulnerability check sends only the public names and versions of
the libraries to osv.dev.

## Conventions (task T04)

- Every error is an `ApiError`: `code`, `message`, `correlationId`, optional `fieldErrors`. Codes are stable names such as
  `NOT_FOUND`, `VALIDATION_FAILED`, `CONFLICT` (a database rule was broken, usually a race), `RATE_LIMITED`.
- Every response carries `X-Correlation-Id`; send your own (8 to 64 characters: letters, digits, `-`, `_`) to trace a request.
- Endpoints that must be safe to retry take an `IdempotencyKey` parameter, read from the `Idempotency-Key` header.
- Schema changes go through Flyway; see `backend/docs/migrations.md`.
