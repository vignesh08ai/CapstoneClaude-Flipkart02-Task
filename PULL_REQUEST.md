# Checkout and order placement (T20 to T25) and a home page with products

Base: `change/pricing-coupons` (PR 6, still open), which is based on `change/variant-images-cart-count` (PR 5),
`change/guest-cart` (PR 4), `change/product-detail-page` (PR 3), `change/search-results-page` (PR 2) and
`feature/storefront-foundation` (PR 1). All are still open and none is merged. This is a **stacked PR** (PR 7):
it contains only this change and must be merged after PRs 1 to 6. Head: `change/checkout-landing`.

## Summary

The owner asked to proceed with checkout and orders and to show some products on the landing page. Both are in this
one change.

**A. Checkout and order placement (T20 to T25; FR-3.1 to FR-3.7, FR-4.2, FR-5.2, FR-2.6, NFR-2, NFR-8b, NFR-8c).**

1. **Order schema (T20, migration V7).** `orders`, `sub_order` (one per seller), `order_line` (copies of price, M.R.P.,
   coupon share and the category's **return window**), `payment_attempt`, `sub_order_status_event` (first row `PLACED`).
   The `return_request` table named in T20 is left to T33.
2. **Inventory (T21).** `InventoryService.deduct`: one conditional `UPDATE ... WHERE available >= n` per variant, in
   ascending variant id, all or nothing, only inside a transaction, `CHECK (available >= 0)` as the last defence.
3. **Mock payment (T22).** `PaymentGateway` interface, `MockPaymentGateway` (outcome chosen by a documented test token),
   `PaymentService` (3 s limit, authorise then capture, void on failure, COD pending with no fee). No card data is ever
   accepted or stored.
4. **`POST /api/v1/orders` and `GET /api/v1/orders/{id}` (T23).** One transaction: lock the cart; replay or refuse a
   repeated `Idempotency-Key`; price the cart with the cart's own pricing run and compare with the total the customer saw;
   re-check the coupon and use it up with one conditional UPDATE; deduct stock; take the payment; write the order, one
   shipment per seller, the lines and the `PLACED` event; empty the cart. Any failure leaves no order, stock unchanged and
   the coupon use unchanged. A short-stock refusal names every short line and lowers or removes them in the cart (FR-3.4).
   Order numbers are random (`SF-7K3Q-9XM2-4TBD`), orders are readable only by the session that placed them, placing is
   rate limited (10 a minute per client address).
5. **Concurrency tests (T24).** Real parallel requests, see Test Evidence.
6. **Checkout and confirmation screens (T25).** `/{en,hi}/checkout` and `/{en,hi}/orders/{id}/confirmation`, with a
   "Proceed to checkout" link in the cart.

**B. Home page.** `/en` and `/hi` now show links to the 7 categories and three sections of the search page's product
cards (top rated, biggest deals, new arrivals) from the existing search API (no backend change), with a plain message
(categories still shown) when the backend is down. The page is rendered per request with the shop's answers reused for
5 minutes, so `next build` no longer needs a backend.

Decisions D-36 to D-45 record every choice (order number format, request validation, mock payment tokens, stock
adjustment, price and coupon checks, concurrency design, personal data, storage, home page, checkout screens).

## Changes Made

### Documents

- `requirements.md` - wording only: FR-3.1 says the PIN is six digits, the first not 0; FR-3.4 says how the cart is adjusted.
- `design-review.md` - D-36 to D-45, D-32 updated to say the usage count is now built, open items 9 and 10 (what the owner should confirm; personal data not encrypted).
- `architecture.md` - Inventory, Checkout & Order and Payment rows (built), web frontend row, data model (order tables, `PAYMENT_ATTEMPT`, status events), home page paragraph, checkout sequence diagram (the real flow), NFR-2, NFR-8b, NFR-8c, two risk rows.
- `impl-plan.md` - T20 to T25 Done (with their known gaps), T13 row mentions the home page, M2 reached, risk rows, counts.
- `README.md` - orders endpoints, request body, mock payment test tokens, personal data note, checkout, confirmation and home page bullets, rate limit and payment time limit, decision range.
- `backend/docs/migrations.md` - V7.
- `CHANGELOG.md` - Added, Changed, Security, Not yet built.
- `verification-report.md` - republished by the suite. `code-review.md` - not touched: no review findings were fixed.
- `PULL_REQUEST.md` - this description.

### Backend code

- New packages `inventory/`, `payment/`, `order/` (`OrderController`, `OrderService`, `OrderRepository`, `OrderRequest`, `OrderResponse`, `OrderIds`, `TokenOnlyForPrepaid`) and `cart/CartForCheckout` (the only way the order code reaches the cart; reuses `CartService`'s pricing run, so there is no second pricing implementation).
- `db/migration/V7__orders.sql` (new). V1 to V6 untouched.
- `pricing/CouponRepository.consumeUse` (the conditional UPDATE). `cart/CartRepository` and `CartService`: return window and stock on each row, `pricedFully`, cart lock, fit-to-stock.
- `common/api/ApiError`, `ApiException`, `GlobalExceptionHandler`: optional `details`; body errors now name the exact field; the database's own message (which can quote a whole row) is no longer logged, only the SQL state.
- `common/ratelimit/*`, `application.properties`: `storefront.rate-limit.order-place-per-minute` (10) and `storefront.payment.timeout` (3s).

### Frontend code

- `src/lib/orders.ts` (place and read an order, field checks, failure classification, idempotency key), `src/lib/home.ts` (home sections), `src/lib/api.ts` (`details`, `revalidate`), `src/lib/cart.ts` (`clearCartCount`).
- `src/components/CheckoutView.tsx`, `OrderConfirmationView.tsx`, `HomeSections.tsx`, a checkout link in `CartView.tsx`; pages `checkout/`, `orders/[id]/confirmation/`, home `page.tsx`.
- `messages/en.json`, `messages/hi.json` (Hindi is a draft, D-14), `globals.css`.

### Tests

- Backend (452 tests in the report, was 318): `OrderPlacementIT` (25: happy path, split per seller, totals identical to the cart, return window copied and unaffected by later changes, every payment method, coupon use at placement, dead coupon, 12 orders racing for 3 coupon uses, short stock, sold-out line, price change, empty cart, each payment failure leaves nothing changed, retry, 3 s timeout), `OrderSafetyIT` (16: idempotent replay, key reuse conflict, key rules, **an 8-way double submit makes one order**, two tabs, **24 buyers racing for 5 units with carts in opposite order never oversell and sold + remaining = initial**, **20 buyers for the last unit**, failed payments under load, access control between sessions, rate limit, **personal data absent from the log**), `OrderValidationIT` (58: bad PINs, phones, emails, names, addresses, tokens including card numbers, totals, missing sections, broken bodies, no column can hold a credential, a token is not stored), `OrderRollbackIT` (a failure after payment rolls back and voids), `InventoryServiceIT` (10, including opposite-order deadlock test), `PaymentServiceTest`, `MockPaymentGatewayTest`, `OrderIdsTest`, `MigrationIT` (V7 constraints), and three acceptance tests in `RequirementsAcceptanceIT` that order every category of the real 504-product seed with UPI, card and COD (FR-3.1 to FR-3.7, FR-4.2, FR-5.2, NFR-2).
- Frontend (495 tests in 22 files, was 355): `checkout.test.tsx` (40: labels, inline errors, PIN cases, double click, one key per attempt and reuse on retry, new key after a change, every failure message, axe in English and Hindi), `confirmation.test.tsx` (11), `home.test.tsx` and `pages.test.tsx` (home with products, backend down, axe), `orders.test.ts`, `home.test.ts` (an empty reused answer is asked again live), `api.test.ts`, `cart.test.tsx` (checkout link).
- `frontend/scripts/smoke.mjs` - 129 checks (was 101): home products in the HTML, 5-minute reuse, a second server whose backend never existed still renders the home page, order placement through the proxy (cookie, CSRF, key, 201/200/409/402), another session gets "not found", the checkout and confirmation pages.
- `verify/docs/verify-docs.mjs`, `selftest.mjs`, `run-all.mjs` - **checks that were legitimately stale were updated, not weakened:** the endpoint check lists the two order endpoints by hand and reads the order controller; the self-test situation "an endpoint no controller serves" used `GET /api/v1/orders`, which is real now, so it uses `/api/v1/wishlist`, and two situations were added for orders (44, was 42); the report no longer says checkout is not built.
- **A mistake of mine in a new test was found by the full run and fixed in the test:** it changed every category's return window and restored only one, which broke `RequirementsAcceptanceIT` (shared database). It now restores them all.

## Test Evidence

Run with `node run-all.mjs --publish` in `verify/` on the working tree of this branch before the commit (my dev
servers stopped first, ports 8080 and 3100 confirmed free). Logs: `verify/reports/logs/`.
Result: **15 of 15 steps passed.**

```text
Backend:   Maven summary: Tests run: 451, Failures: 0, Errors: 0, Skipped: 0 (the published report counts 452 in 36 classes)   (was 318)
           All coverage checks have been met. (97.6% lines, 89.7% branches; gate 95% / 84%)
Frontend:  Test Files  22 passed (22)
           Tests  495 passed (495)   (was 355)
           Statements 99.61%, Branches 97.18%, Functions 100%, Lines 99.71%
           (gate 97 lines / 95 functions / 92 branches / 97 statements)
Smoke:     All smoke checks passed. (129 checks, was 101)
Scans:     npm audit: found 0 vulnerabilities; OSV: no known vulnerabilities in 130 dependencies
Documents: 39 checks passed, 0 failed, 0 warnings; 9 diagrams, 0 invalid; self-test passed (44 situations)
```

No coverage gate was lowered. `next build` passes with the backend off.

After the suite the dev backend and frontend were restarted (sample data on) and used live through the real `/api`
proxy on port 3100, with a real session (script of plain HTTP calls):

- **Landing page:** `/en` HTML has 24 product cards in three sections (8 each) with the real product names from the sample catalogue (a table lamp, a T-shirt, a flour), 7 category links and pictures through the image optimiser; `/hi` has Hindi names and Hindi section headings. A first live check had found "There are no products to show yet." because an answer fetched before the sample data had loaded was reused for 5 minutes. **Fixed**: an empty reused answer is now always asked again live (unit test added); the page then showed the products at once.
- **Order across two sellers, with a coupon, Cash on Delivery:** two items from BlueOak Traders (2 x Rs 77,234) and Kaveri Enterprises (1 x Rs 66,411), `SAVE10` applied (Rs 150 off, the cap): `201`, order `SF-M1MG-MVKQ-DG0Q`, two shipments whose totals are exactly the cart's (Rs 1,54,363.10 and Rs 66,365.90), return windows 7 and 10 days copied onto the lines, `PENDING` payment, cart emptied and its coupon removed.
- **Double submit** with the same key and body: `200` and the same order number. The same key with another payment method: `409 IDEMPOTENCY_KEY_REUSED`.
- **Failing mock card** (`tok_declined`): `402 PAYMENT_DECLINED` ("you have not been charged"), the item still in the cart; `tok_timeout`: `402 PAYMENT_TIMEOUT`; then UPI with `tok_success`: `201`, `CAPTURED`.
- **Bad PIN `012345`:** `400`, `fieldErrors` names `address.pin`.
- **Insufficient stock:** one shopper held the last 2 units of a low-stock variant, another bought both; the first got `409 INSUFFICIENT_STOCK` ("... (sold out) ... Your cart has been updated"), `details.lines[0].action` `REMOVED`, and the cart was emptied of it.
- **Wrong expected total:** `409 PRICE_CHANGED` with the current total.
- **Access control:** the confirmation page HTML is the shell only (no order data in it); the owner session reads the order (address, contact, shipments); **another session gets `404 ORDER_NOT_FOUND` with the same body as for an order that does not exist; no session gets `401`.**

## Known Limitations

- **Stacked PR.** PRs 1 to 6 are not merged; merge them first, then retarget this PR to `main`.
- **Personal data is NOT encrypted at rest (NFR-8c only partly met, D-42).** Name, phone, email and address are plain columns. They are never logged (tested). Encrypted storage of the managed database (T35), the retention job and any column encryption (T37) are still to do; the owner should decide whether column encryption is required before release. No card data is stored (tested).
- **Payment runs inside the order transaction (D-4).** Safe only for the mock, which answers at once; a real gateway needs the redesign in T44 first. A late authorisation after a timeout, which a real gateway can produce, is not exercised.
- **The pages were tested in jsdom (axe in English and Hindi) and through the real API and proxy, not in a real browser.** The checkout and confirmation screens, layout, colour contrast, focus behaviour and the home page's look have not been seen (T38). I also could not check the Next.js image optimiser against the real `placehold.co` (the dev log showed upstream timeouts and 502s for some pictures; the HTML references them correctly).
- **No order tracking yet.** The order's overall status is a placeholder (the shipments' status, or "in progress") until T29; there is no "My orders" list and no lookup by order number and phone or email (T29, T30), so a guest who loses the cookie cannot see the order again. A cancelled order does not give its coupon use back (not decided, T31).
- **Decisions the owner should confirm (D-36 to D-45):** order number format; phone rule (10 digits starting 6 to 9) and free-text state/city (no PIN-to-state check); the 3 s payment limit and a demonstration payment menu in the page; that short stock lowers or removes lines rather than ordering a smaller quantity; that a coupon that stopped qualifying refuses the order; 10 order attempts a minute per client address (per server, shared by everyone behind one address); the "Biggest deals" definition (highest percentage off among the 50 best rated, because the API has no discount sort) and 5 minutes of reuse on the home cards (prices and stock there can be 5 minutes old).
- **The home page is rendered on every request** (answers reused for 5 minutes), no longer built ahead of time; the first request after a start costs two backend searches per language.
- **The mock tokens are the only way to try payment outcomes**; a card number sent as a token is refused with 400 by design.
- **Hindi text** is a draft and needs a native review (D-14).
- The 10 per line and 50 per cart limits remain guesses (D-24). CI has not run on GitHub yet and Docker is not installed (as in PRs 1 to 6). `npm audit` for the verification tooling reports 4 low-severity findings; the gate is moderate or worse and it passes.

## Reviewer Checklist

- [ ] Place an order from two sellers with `SAVE10`: the confirmation shows one shipment per seller, the same totals as the cart, return windows per line, the delivery address and an order number like `SF-XXXX-XXXX-XXXX`.
- [ ] Double-click Place order: one order. Retry after a failed payment: same key, one order; change the payment method: new attempt.
- [ ] Card or UPI with each demonstration result: declined, insufficient funds and timeout each say you were not charged, keep the form filled and the cart intact.
- [ ] Two browsers, last unit in stock: one order, the other gets a clear message and an adjusted cart.
- [ ] Open the confirmation URL in another browser: "We could not find this order".
- [ ] A PIN starting with 0, a short phone number and a bad email are marked next to their fields, in English and Hindi, with the cursor on the first.
- [ ] The home page shows three sections of products in both languages; stop the backend and reload: the categories and a plain message remain.
- [ ] `OrderSafetyIT` and `OrderPlacementIT` pass repeatedly; coverage gates were not lowered; `node run-all.mjs` in `verify/` gives 15 of 15.
- [ ] Documents agree: FR-3.1 to FR-3.7, D-36 to D-45, T20 to T25, migration V7, the order endpoints and test tokens in the README.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
