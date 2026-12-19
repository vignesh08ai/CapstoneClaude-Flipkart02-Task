# Pricing, coupons and the priced cart screen (T15, T15a, T19)

Base: `change/variant-images-cart-count` (PR 5, still open), which is based on
`change/guest-cart` (PR 4), `change/product-detail-page` (PR 3),
`change/search-results-page` (PR 2) and `feature/storefront-foundation` (PR 1).
All are still open and none is merged. This is a **stacked PR** (PR 6): it contains
only this change and must be merged after PRs 1 to 5. Head: `change/pricing-coupons`.

## Summary

The owner lifted the hold on pricing. This change builds the rules already decided in
`requirements.md` (FR-2.2, FR-2.5 to FR-2.10) and finishes the pricing part of the cart screen.

1. **Pricing (T15).** `GET /api/v1/cart` returns a priced breakdown, in integer paise, calculated again on
   every read and change: per line the unit price, M.R.P., `percentOff` and quantity x price; **one
   shipment per seller** with its items value, coupon share, delivery charge (Rs 40, free when the shipment is
   Rs 500 or more after discounts; exactly 50,000 paise is free, 49,999 is charged) and total; and the
   cart totals (M.R.P. total, items value, product discount, coupon discount, delivery, grand total).
   Cash on Delivery adds no fee and totals never go below zero. The arithmetic is a pure module
   (`com.storefront.pricing.Pricing`, `Discounts.percentOf`, `Discounts.allocate`): no floating point,
   nearest paisa halves up, largest-remainder sharing so shares always add up exactly (D-30).
2. **Coupons (T15a).** Migration V6 (`coupon` table, code unique without regard to case; `cart.coupon_id`, one
   per cart). `POST /api/v1/cart/coupon` applies, `DELETE /api/v1/cart/coupon` removes. Each refusal has its
   own code and plain reason: `COUPON_NOT_FOUND` (404), `COUPON_NOT_YET_VALID`, `COUPON_EXPIRED`,
   `COUPON_MIN_ORDER_NOT_MET`, `COUPON_USAGE_LIMIT_REACHED`, `CART_EMPTY` (422). **A coupon is re-checked on every
   read and change**: when it stops qualifying the cart returns it as `applied: false` with the reason and takes
   nothing off (D-31). Applying **never raises the usage count**: that happens when an order is placed (T23,
   D-32), which must re-validate. Applying is **rate limited** to 10 a minute per client address (D-33).
   Five deterministic sample coupons come with the sample catalogue (D-34), listed in the README.
3. **Cart screen (T19).** `/en/cart` and `/hi/cart` group lines by seller shipment, show % off and the M.R.P.
   struck through (with the words "M.R.P." for screen readers), each shipment's delivery charge or "Free
   delivery" (or how much more is needed), a coupon box (apply, remove, a plain reason for every refusal,
   live-region announcements, focus moves sensibly), a notice when an applied coupon no longer qualifies, and
   price details. Every amount goes through `formatPaise`; the page never adds money (D-35). The "delivery and
   coupons come later" note is gone. The product page never mentioned pricing being on hold, so it is unchanged.

## Changes Made

### Documents

- `requirements.md` - one sentence in FR-2.6: a coupon that stops being valid after the cart changes is shown as not applied, with the reason, and is not charged.
- `design-review.md` - new decisions D-30 (rounding, sharing, caps, delivery not discounted), D-31 (re-check on every read, eligibility basis), D-32 (usage count at placement only), D-33 (rate limit), D-34 (sample coupons), D-35 (cart screen); D-26 marked as replaced; open item 8 lists what the owner should confirm.
- `architecture.md` - web frontend, Cart and Pricing rows, data model (coupon applied on cart), cart paragraph, risks, NFR-8a.
- `impl-plan.md` - T15, T15a and T19 Done; critical-path track C; blocker table and risk row updated; test counts.
- `README.md` - cart screen bullet, cart endpoints, pricing rules, refusals, rate limit, sample coupon table, number of decisions.
- `backend/docs/migrations.md` - V6.
- `CHANGELOG.md` - Added, Changed, Security, Not yet built.
- `code-review.md` - one stale "pricing on hold" line in a list of outstanding items; no findings were fixed.
- `verification-report.md` - republished by the suite.
- `PULL_REQUEST.md` - this description.

### Backend code

- `pricing/` (new package): `Pricing` (pure calculation), `Coupon`, `CouponType`, `CouponProblem`, `CouponRules` (pure eligibility), `CouponRepository`, `CouponSeedRunner`.
- `common/money/Discounts.java` - `percentOf`, `allocate`; `percentOff` is now integer-only (same results).
- `db/migration/V6__coupons.sql` (new). V1 to V5 untouched.
- `cart/CartResponse`, `CartRepository`, `CartService`, `CartController` - priced response, coupon apply and remove, seller on each line.
- `common/ratelimit/RateLimitConfig`, `RateLimitProperties`, `application.properties` - `storefront.rate-limit.coupon-apply-per-minute` (default 10).

### Frontend code

- `src/lib/cart.ts` - new response fields, `applyCoupon`, `removeCoupon`, coupon error codes.
- `src/components/CartView.tsx` - shipments, % off and M.R.P., coupon box, price details, announcements and focus.
- `messages/en.json`, `messages/hi.json` - new text; the "pricing note" is removed. `globals.css` - styles.

### Tests

- Backend (318 tests, was 249): `DiscountsTest` (rounding, allocation, a 20,000-round property test: shares add up exactly, never negative, never above the line, within one paisa of exact), `PricingTest` (each rule, boundary 49,999 / 50,000, coupon never below zero, a 20,000-cart property test), `CouponRulesTest` (each reason and boundary), `PricingIT` (30 tests: breakdown, shipments, every refusal, one per cart, remove, re-check after a cart change, expiry and usage limit while in the cart, sessions cannot see or touch each other's coupon, CSRF, parallel applies), `CouponRateLimitIT`, `CouponSeedRunnerIT`, and two acceptance tests in `RequirementsAcceptanceIT` that price every in-stock variant of the real seed (FR-2.2, 2.5 to 2.10). `CartIT` updated.
- Frontend (355 tests in 17 files, was 324): `cart.test.tsx` (% off and M.R.P., shipments and delivery, totals after a change, apply, remove, each refusal, empty code, network failure, a coupon that stops qualifying, Hindi, lakh grouping, axe in English and Hindi for every new state), `cart.test.ts`.
- **A flaky test was fixed, not skipped.** "ignores a second click while a change is still being made" (and the same test for the Add to cart button) clicked twice with `Promise.all`, which depends on timing; on the unmodified code it failed once in 6 runs on a loaded machine and it failed in the first full run of this change. Both now hold the server's answer back so the order is certain.
- `frontend/scripts/smoke.mjs` - 101 checks (was 97): the stand-in backend is priced and has coupon endpoints.
- `verify/docs/verify-docs.mjs` and `selftest.mjs` - **a check was legitimately stale and was updated, not weakened**: "Every endpoint in README exists in a controller" listed the cart endpoints by hand, so it now also expects `POST` and `DELETE /api/v1/cart/coupon`; the self-test has one new situation that removes the coupon row from the README (42 situations, was 41).

## Test Evidence

Run with `node run-all.mjs --publish` in `verify/` on the working tree of this branch before the commit (dev
servers stopped first, ports 8080 and 3100 confirmed free). Logs: `verify/reports/logs/`.
Result: **15 of 15 steps passed.**

```text
Backend:   Tests run: 318, Failures: 0, Errors: 0, Skipped: 0   (was 249)
           All coverage checks have been met. (98.0% lines, 89.4% branches; gate 95% / 84%)
Frontend:  Test Files  17 passed (17)
           Tests  355 passed (355)   (was 324)
           Statements 99.39%, Branches 97.88%, Functions 100%, Lines 99.54%
           (gate 97 lines / 95 functions / 92 branches / 97 statements)
Smoke:     All smoke checks passed. (101 checks, was 97)
Scans:     npm audit: found 0 vulnerabilities; OSV: no known vulnerabilities in 130 dependencies
Documents: 39 checks passed, 0 failed; 9 diagrams, 0 invalid; self-test passed (42 situations)
```

No coverage gate was lowered. The only check changed is the stale endpoint list described above.

After the suite the dev backend and frontend were restarted (sample data on) and used live through the real
`/api` proxy on port 3100:

- Two sellers, both small (Rs 190 and Rs 213): two shipments, Rs 40 delivery each, with "add Rs 310 / Rs 287 for free delivery"; a third item of Rs 810 from a third seller was free. Line % off was 0% and 8%.
- `SAVE10` applied (10% = Rs 121.30 on Rs 1,213; line shares 1900 + 2130 + 8100 = 12,130 paise exactly); `FLAT100` applied (Rs 100; shares 1566 + 1756 + 6678 = 10,000). `OLDDEAL` gave `COUPON_EXPIRED`, `SOON50` `COUPON_NOT_YET_VALID`, `USEDUP` `COUPON_USAGE_LIMIT_REACHED`, an unknown code `COUPON_NOT_FOUND`; after the refusals the cart still held the coupon that was there. Removing the coupon (twice) succeeded and took the discount off.
- `FLAT100` on 2 x Rs 810 applied; reducing to 1 gave `applied: false`, `COUPON_MIN_ORDER_NOT_MET`, discount 0 and total Rs 810; back to 2 it applied again.
- Boundary: 1 x Rs 498 (49,800 paise) paid Rs 40 delivery (total Rs 538); 2 x Rs 250 (50,000 paise) was free (total Rs 500).
- 14 wrong codes in a row: ten answered 404, the rest 429 with `Retry-After`.
- `/en/cart` and `/hi/cart` answered 200. **The page itself was not looked at in a real browser** (see below).

## Known Limitations

- **Stacked PR.** PRs 1 to 5 are not merged; merge them first, then retarget this PR to `main`.
- **Checkout and orders are not built.** The coupon usage count is not raised yet, so a coupon with a usage limit can still be applied by many carts; `placeOrder` (T23) must re-run `CouponRules.check` and raise `used_count` with one conditional UPDATE (D-32). No test of that exists yet.
- **Decisions the owner should confirm (D-30 to D-33):** a coupon never reduces the delivery charge; the minimum order value is measured on the items value after product discounts and before delivery; the tie rule of the largest-remainder sharing; 10 coupon attempts a minute per client address; and whether a cancelled order gives a coupon use back. The refund share of a coupon and "a refunded item never adds delivery" are still only assumptions (D-9, built in T31 and T33).
- **The refusal for a too-small order does not say the minimum amount** on the code box (the server error has no amount); the notice about a coupon already on the cart does.
- **Coupon codes can be tried 10 a minute per client address**, counted per server and shared by everyone behind one address. The specific reasons show that an expired or used-up code exists; that was asked for.
- **There is no admin screen for coupons**: real ones are rows of `coupon`. The sample coupons run only with `STOREFRONT_SEED_ENABLED=true` and must never be enabled in production. Their dates are fixed (valid to 2099).
- **Lines with a stock problem are still priced**; the page already asks the guest to fix them and T23 re-checks stock.
- **The page was tested in jsdom (with axe in English and Hindi) and against the real API through the proxy, not in a real browser.** Layout, colour contrast and screen-reader behaviour of the new sections are unseen (T38).
- **Hindi text** is a draft and needs a native review (D-14).
- The 10 per line and 50 per cart limits remain guesses for the owner to confirm (D-24).
- CI has not run on GitHub yet and Docker is not installed (as in PRs 1 to 5). `npm audit` for the verification tooling reports 4 low-severity findings; the gate is moderate or worse and it passes.

## Reviewer Checklist

- [ ] Add items from two sellers: each shipment shows its own delivery charge or "Free delivery", and the price details add up.
- [ ] Apply `SAVE10`, `FLAT100`, then try `OLDDEAL`, `SOON50`, `USEDUP` and a wrong code: each refusal has its own plain reason and the cart is unchanged.
- [ ] With `FLAT100` applied, reduce the cart below Rs 999: the page says the coupon is not being used and why, the total has no discount; the Remove button works.
- [ ] Keyboard: apply, remove and quantity changes keep focus sensible; the live region announces them.
- [ ] A 50,000-paise shipment is free; 49,999 pays Rs 40 (tests `PricingTest`, `PricingIT`).
- [ ] The usage count of a coupon is unchanged after applying (`used_count`).
- [ ] Coverage gates were not lowered; `node run-all.mjs` in `verify/` gives 15 of 15.
- [ ] Documents agree: FR-2.2, FR-2.5 to FR-2.10, D-30 to D-35, T15, T15a, T19, migration V6.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
