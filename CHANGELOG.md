# Changelog

All notable changes to Storefront are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The project has not
had a release yet, so everything sits under Unreleased.

## [Unreleased]

### Added

- Requirements (`requirements.md`), architecture (`architecture.md`), design
  review with 45 recorded decisions (`design-review.md`) and a dependency-ordered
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
- 452 backend tests and 495 frontend tests, with coverage gates (backend 95%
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
  disabled for them with the reason. Unknown ids show the localised not-found
  page and a failing backend shows a plain error. Product titles in search results now link
  to this page. Hindi text pending review (D-14).
- Guest cart (T17, FR-2.1, FR-2.3, FR-2.4; part of T19): `GET /api/v1/cart`,
  `POST /api/v1/cart/items`, `PATCH` and `DELETE /api/v1/cart/items/{variantId}`
  and `DELETE /api/v1/cart`, stored in PostgreSQL against the guest session
  (migration V4) and removed with it after 30 days. Quantity is limited to stock
  and to 10 per variant, a cart holds at most 50 variants, a refused change
  leaves the cart unchanged, and adding the same variant twice is atomic under
  concurrent requests (D-24, D-25). Add to cart now works on the product page for
  in-stock variants. A cart page at `/en/cart` and `/hi/cart` shows each line's
  catalogue price and quantity x price, with quantity change, remove, stock-limit
  messages and empty, loading and error states, announced to screen readers
  (D-26). It shows no total, delivery charge, discount or coupon: pricing and
  coupons (T15, T15a) are on hold, and the page says so. Hindi text pending
  review (D-14). The 10-per-line and 50-per-cart limits are guesses for the
  owner to confirm.

- Pictures follow the chosen variant (FR-1.5, D-28): `GET /api/v1/products/{id}` returns
  each picture with a `variantId` (`null` = shared by all variants); the product page shows
  the variant's own pictures and falls back to the shared ones. The seed gives each variant
  of a product sold in more than one colour two pictures of its own (1,597 variants); the
  importer reads an optional `images` column in `variants.tsv` with the usual file, line and
  column errors. Migration V5 keeps the search thumbnail a shared picture.
- The Cart link in the header shows the number of items, the sum of quantities (FR-2.11,
  D-27), in English and Hindi, with an accessible name such as "Cart, 3 items". It updates
  after add, change and remove without a reload; a visitor with no session sees no number and
  no session is created; if the cart cannot be read the number is left out; the pages stay
  statically cached.
- Browser tab titles for the cart page ("Your cart") and the product page (the product name,
  escaped), in English and Hindi (D-29).
- Pricing (T15, FR-2.2, FR-2.5, FR-2.7 to FR-2.10): `GET /api/v1/cart` now returns a priced
  breakdown in integer paise, calculated again on every read and change: each line's M.R.P.,
  `percentOff` and quantity x price; one shipment per seller with its delivery charge (Rs 40,
  free from exactly Rs 500 after discounts; Cash on Delivery adds no fee); and the totals (M.R.P.
  total, items value, product discount, coupon discount, delivery, grand total). Totals never go
  below zero. `Discounts.percentOf` and `Discounts.allocate` (nearest paisa, halves up; largest
  remainder, so shares always add up exactly) are tested with 20,000-case property tests (D-30).
- Coupons (T15a, FR-2.6 to FR-2.8): `POST /api/v1/cart/coupon` and `DELETE /api/v1/cart/coupon`,
  one coupon per cart, percent (with cap) or flat, minimum order value, validity window and usage
  limit (migration V6). Each refusal has its own code and plain reason (`COUPON_NOT_FOUND`,
  `COUPON_EXPIRED`, `COUPON_NOT_YET_VALID`, `COUPON_MIN_ORDER_NOT_MET`,
  `COUPON_USAGE_LIMIT_REACHED`, `CART_EMPTY`). A coupon that stops qualifying after the cart changes
  is shown as not applied, with the reason, and is not charged (D-31). Applying never changes the
  usage count; that is raised when an order is placed (T23, D-32). Applying is rate limited to 10 a
  minute per client address (D-33). Five sample coupons (`SAVE10`, `FLAT100`, `OLDDEAL`, `SOON50`, `USEDUP`)
  are added with the sample catalogue and listed in the README (D-34).
- Cart page pricing (T19, FR-2.2, FR-2.5 to FR-2.10): lines grouped by seller shipment with % off and the
  M.R.P. struck through (readable by screen readers), per-shipment delivery charge or "Free
  delivery", a coupon box with plain reasons and live-region announcements, and price details; all
  amounts are formatted with `formatPaise` (D-35). English and Hindi; Hindi pending review (D-14).

- Checkout and order placement (T20 to T25, FR-3.1 to FR-3.7, FR-4.2, FR-5.2, FR-2.6, NFR-2):
  `POST /api/v1/orders` places an order from the guest's cart in one transaction (migration V7):
  the cart is locked, a repeated `Idempotency-Key` returns the original order (200) or is refused
  when the request differs (409), the cart is priced again with the cart's own pricing run and
  compared with the total the customer saw (409 `PRICE_CHANGED`), the coupon is re-checked and its
  use is counted with one conditional UPDATE, stock is deducted atomically (one conditional UPDATE
  per variant, in variant id order), the mock payment is taken, and the order is split into one
  shipment per seller with lines that copy price, coupon share and the category's return window.
  Short stock is refused with every short line named and the cart lowered or emptied of them
  (D-39); a failed mock payment (`tok_declined`, `tok_insufficient_funds`, `tok_timeout`, `tok_slow`
  with a 3 s limit) leaves no order, the stock as it was and the coupon use unchanged; if saving
  fails after payment the payment is voided. `GET /api/v1/orders/{id}` returns an order to the
  session that placed it only; anyone else gets the same "not found" as for a number that does not
  exist. Order numbers are random (`SF-7K3Q-9XM2-4TBD`, D-36). Placing is limited to 10 a minute per
  client address. Personal data is kept out of the logs. Decisions D-36 to D-43.
- Checkout and confirmation screens (T25) at `/en/checkout`, `/hi/checkout` and
  `/{en,hi}/orders/{id}/confirmation`: labelled form with inline PIN, phone and email checks, three
  payment choices with a marked demonstration-result menu for the mock gateway, one Idempotency-Key per
  attempt reused on retry, protection against double clicks, plain handling of price changes, short stock,
  coupons that stopped qualifying, each payment failure and network errors, and a confirmation with the
  order number, delivery address, shipments, return windows and totals. A "Proceed to checkout" link is
  in the cart. English and Hindi; Hindi pending review (D-14); decision D-45.
- The home page shows products (D-44): links to the 7 categories and three sections of the search
  page's product cards (top rated, biggest deals, new arrivals) from the existing search API, rendered
  per request with answers reused for 5 minutes (an empty answer is always checked again), and a plain
  message with the categories still shown when the backend is down; `next build` no longer needs a backend.

### Changed

- `ApiError` has an optional `details` object for refusals that give the client facts to act on (stock
  left per line, the current total). Invalid request bodies now name the exact field (`address.pin`) in
  `fieldErrors` where before every field of a body was reported as `request`.
- The database's own messages (which can quote a whole row) are no longer logged for integrity errors;
  only the SQL state is.
- `GET /api/v1/products` is now also used by the home page with `inStock=true`; no change to the API.
- Document checks: "Every endpoint in README exists in a controller" now also expects the two order
  endpoints and reads the order controller, the self-test's "endpoint no controller serves" situation uses
  a different made-up address (`/api/v1/orders` is real now) and it has two new situations (44), and the
  verification report no longer says checkout is not built.
- The cart screen no longer says that delivery charges and coupons come later, and the cart response
  has new fields (`percentOff`, `lineMrpPaise`, `couponSharePaise`, `sellerId` per line; `coupon`,
  `shipments`, `totals`); the old fields are unchanged.
- The document check "Every endpoint in README exists in a controller" now also expects the two coupon
  endpoints (it listed the cart endpoints by hand); the self-test has one new situation (42).
- `Discounts.percentOff` now uses integer arithmetic only (same results as before).

- The cart line picture is now the line's own variant picture or a shared one; before, a
  variant with no picture of its own could show another variant's picture.
- A fractional number where a whole number is expected in a JSON body (for example a quantity of
  1.5) is now rejected with 400 instead of being cut to a whole number
  (`spring.jackson.deserialization.accept-float-as-int=false`).
- The document check "Every endpoint in README exists in a controller" now also reads the cart
  controller and matches whole addresses (`DELETE /api/v1/cart` is no longer satisfied by the
  line for `DELETE /api/v1/cart/items/{variantId}`); the self-test has two new situations (41).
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
- Rate limit on session creation, on coupon attempts and on order placement (10 a minute per client address); 429 responses carry `Retry-After`.
- No card number, UPI id or token is ever stored (a test proves no column could hold one) and a card number sent as a payment token is refused. Name, phone, email and address never reach the logs (tested). **They are not encrypted at rest yet** (D-42).
- Search input is escaped, parameterised, and fuzz-tested (700 requests).
- No known vulnerabilities in the 130 Maven dependencies (OSV) or the frontend
  (`npm audit`).

### Removed

- Redis from the first release (sessions live in PostgreSQL, decision D-17).
  Login, OTP and Redis-related tasks T08, T16 and T18 were dropped from the plan.

### Not yet built

- Order tracking, cancellation and returns (T26 to T34 and their screens), the "My orders" list and the
  lookup by order number and phone or email (T29, T30). The overall order status is only a placeholder
  (the shipments' status, or "in progress") until T29.
- Encryption of personal data at rest, the retention job and the audit log (T35, T37): NFR-8c is only partly met.
- Whether a cancelled order gives its coupon use back (decided with T31).
