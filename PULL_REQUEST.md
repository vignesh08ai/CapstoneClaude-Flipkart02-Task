# Guest cart (T17): add to cart works, with a minimal cart page

Base: `change/product-detail-page` (PR 3, still open), which is based on
`change/search-results-page` (PR 2, still open), which is based on
`feature/storefront-foundation` (PR 1, still open). This is a **stacked PR**
(PR 4 of 4): it contains only the cart change and must be merged after PRs 1 to 3.
Head: `change/guest-cart`.

## Summary

This builds task T17 (FR-2.1, FR-2.3, FR-2.4) end to end, and the part of the
frontend cart screen (T19) that needs no pricing rules. Backend: a guest cart
stored in PostgreSQL against the guest session (migration V4), with
`GET /api/v1/cart`, `POST /api/v1/cart/items`,
`PATCH /api/v1/cart/items/{variantId}`, `DELETE /api/v1/cart/items/{variantId}`
and `DELETE /api/v1/cart`. Quantity is limited to stock and to 10 per variant,
a cart holds at most 50 variants, a refused change leaves the cart unchanged, a
sold-out variant cannot be added (FR-1.6), adding the same variant again
increases its line atomically, and one guest can never reach another's cart.
The cart is removed with its session (30 days after the last visit). Frontend:
Add to cart now works on the product page for in-stock variants (still disabled,
with the reason, for sold-out ones), there is a Cart link in the header, and a
cart page at `/en/cart` and `/hi/cart` with lines, quantity change, remove,
stock-limit messages and empty, loading and error states.

**Pricing is on hold (T15, T15a) and was not built:** no total, subtotal,
delivery charge, discount or coupon, in the API or on the page. Each line shows
only the catalogue unit price and quantity x price, in integer paise, and the page
says that delivery charges, discounts and coupons are added later.

## Changes Made

### Documents

- `design-review.md` - new decisions D-24 (limits: 10 per line, 50 lines, no stock reservation, expiry with the session, no exact stock in the cart), D-25 (a refused change leaves the cart unchanged; reads do not change data; add is not idempotent, set is) and D-26 (cart screen runs in the browser and needs JavaScript; no totals; no header count).
- `architecture.md` - Cart row (built versus on hold), ER diagram (`CART_ITEM`), a paragraph after section 6.1, web frontend and product page rows.
- `impl-plan.md` - T17 Done; T19 Partial with exactly what was and was not built; T14 note; track C; risk row; test counts.
- `README.md` - new "Guest cart" section with the endpoints, the frontend bullets, decisions range D-1 to D-26.
- `backend/docs/migrations.md` - list of migrations including V4, and the `TRUNCATE ... CASCADE` note.
- `CHANGELOG.md` - Added (cart) and Changed (fractional numbers rejected; endpoint check).
- `requirements.md` - not changed. FR-2.1, FR-2.3, FR-2.4 and FR-1.6 already say what was built; the 10 and 50 limits are recorded in D-24 as guesses for the owner to confirm.
- `code-review.md` - not changed (no review findings were fixed).
- `verification-report.md` - republished by the suite.
- `PULL_REQUEST.md` - this description.

### Backend code

- `backend/src/main/resources/db/migration/V4__guest_cart.sql` (new) - `cart` (key: session id) and `cart_item` (key: session id and variant id), both `ON DELETE CASCADE`, quantity must be positive. New tables only.
- `backend/src/main/java/com/storefront/cart/` (new) - `CartController`, `CartService`, `CartRepository` (JdbcClient), `CartResponse`. The add is one `INSERT ... ON CONFLICT DO UPDATE ... WHERE` statement that enforces stock and the line limit.
- `backend/src/main/resources/application.properties` - `spring.jackson.deserialization.accept-float-as-int=false`: found by the new fuzz test, a quantity of `1.5` was silently accepted as 1.
- `backend/src/test/.../session/*IT.java` (four files) - `TRUNCATE guest_session CASCADE`, because the new tables reference it.

### Frontend code

- `frontend/src/lib/cart.ts` (new) - cart client built on `session.ts` (browser only, session started on first write, CSRF header, one retry when the session is stale).
- `frontend/src/components/CartView.tsx`, `AddToCartButton.tsx` and `frontend/src/app/[locale]/cart/page.tsx` (new); `ProductDetailView.tsx` uses the button; `Header.tsx` has the Cart link.
- `frontend/messages/en.json`, `hi.json` - new `Cart` strings and product strings; the "coming soon" text is removed. Hindi is a draft and needs human review (D-14).
- `frontend/src/app/globals.css` - cart styles.

### Verification tooling

- `verify/docs/verify-docs.mjs` - the endpoint check was legitimately stale: it knew only the products and session controllers, so it now also reads `CartController` and matches whole addresses (before, `DELETE /api/v1/cart/items/{id}` would have counted as documenting `DELETE /api/v1/cart`). Checks were not weakened.
- `verify/docs/selftest.mjs` - two new situations (a cart endpoint the README forgot; a cart endpoint no controller serves); 41 in total, was 39.

### Tests

- `backend/src/test/java/com/storefront/cart/CartIT.java` (new, 34 tests): empty cart; price and quantity x price and no total fields; Hindi titles; no-store; order of lines; 401 and 403 on every call; add increases one line; unknown variant 404; sold-out 409; stock limit refused with the cart unchanged; limit of 10; 50-line cap; stock that drops after adding; set, repeat and refuse; remove (also a missing line); empty cart; **two sessions cannot see or change each other's carts**; **24 bad bodies** (wrong types, zero, negative, fractional, huge, SQL text, null, arrays) and bad addresses; **simultaneous adds to one line** (12 threads at a stock of 3: exactly 3 succeed), simultaneous adds that all fit, shoppers competing for the same stock, simultaneous first adds from one session; expired session; **cleanup of expired sessions removes their carts**; ending a session deletes the cart; a deleted variant leaves the cart; schema rules.
- `backend/src/test/java/com/storefront/RequirementsAcceptanceIT.java` - one new test that runs FR-1.6, FR-2.1 and FR-2.4 against **every variant of the real seed** (sold-out variants are refused; each other variant accepts the most that fits and refuses one more, leaving the cart unchanged).
- `frontend/src/lib/cart.test.ts` (new) and `frontend/src/components/cart.test.tsx` (new, 39 tests): loading, empty, error and retry, quantity change with focus kept and announcement, the stock-limit and line-limit messages, refusals in plain words, remove with focus moved to the heading, ignoring a second click while busy, Hindi, axe checks (English and Hindi, every state), the Add to cart button (success, double click, sold-out, each refusal, network error), no session created by looking. Header and product page tests updated.
- `frontend/scripts/smoke.mjs` - 14 new checks (86 in total, was 72) with a stand-in cart backend: refused without a cookie, CSRF, add, stock limit, change, remove through the proxy; cart pages in both languages; Add to cart enabled.

## Test Evidence

Run with `node run-all.mjs` in `verify/` on the working tree of this branch
before the commit (dev servers stopped first). Logs: `verify/reports/logs/`.
Result: **15 of 15 steps passed.**

```text
Backend:   Tests run: 241, Failures: 0, Errors: 0, Skipped: 0   (was 206)
           All coverage checks have been met. (97.5% lines, 87.6% branches; gate 95% / 84%)
Frontend:  Test Files  16 passed (16)
           Tests  284 passed (284)   (was 227)
           Statements 99.73%, Branches 98.55%, Functions 100%, Lines 99.69%
           (gate 97 lines / 95 functions / 92 branches / 97 statements)
Smoke:     All smoke checks passed. (86 checks, was 72)
Scans:     npm audit: found 0 vulnerabilities; OSV: no known vulnerabilities in 130 dependencies
Documents: 39 checks passed, 0 failed; 9 diagrams, 0 invalid; self-test passed (41 situations)
```

After the suite, the dev backend and frontend were restarted and the cart was
used through the frontend proxy on port 3100 (add, view, change quantity, stock
limit, remove); see the final report of the change.

## Known Limitations

- **Stacked PR.** PRs 1 to 3 are not merged; merge them first, then retarget this PR to `main`.
- **No totals, discounts, delivery charge or coupons** (T15, T15a on hold). FR-2.2 and FR-2.5 to FR-2.10 are not built. T19 is only partly built: not built are % off per line, coupon entry, per-shipment delivery charge, and totals.
- **The limits of 10 per variant and 50 variants per cart are guesses** (D-24) for the owner to confirm. They are constants in `CartService` and shown to the page by the API.
- **A refused change is refused, not adjusted** (D-25). Clamping to the stock instead is a small change if preferred.
- **The cart does not reserve stock.** Two guests can hold the last unit; the order flow (T23, not built) must re-check and refuse.
- **The 50-line cap is a soft limit** under heavy simultaneous adds from one session: it is checked before the insert, not inside it, so a few more than 50 are possible. The stock and per-line limits are exact.
- **Add to cart and the cart page need JavaScript** (D-26), because the cart belongs to the session cookie. The cart page starts with "Loading your cart".
- **No item count in the header**, only a Cart link (D-26).
- **A removed line cannot be undone**, and there is no "empty cart" button on the page (the API has one).
- **The cart page has no browser tab title of its own.**
- **Hindi text** is a draft and needs a native review (D-14).
- **Colour contrast** and the look on real phones are not machine-checked (T38).
- The cart is only tested against embedded PostgreSQL and a stand-in backend in the browser tests; CI has not run on GitHub yet and Docker is not installed (as in PRs 1 to 3).

## Reviewer Checklist

- [ ] Add to cart on `/en/products/{id}` adds one item and announces it with a link to the cart; a sold-out variant stays disabled with the reason.
- [ ] `/en/cart` and `/hi/cart` show lines with unit price and quantity x price, and no total.
- [ ] Quantity changes and remove work with the keyboard; at the stock limit the + button is inactive and says why.
- [ ] A second browser (or private window) has its own empty cart.
- [ ] `curl` without the cookie gets 401, without `X-CSRF-Token` gets 403.
- [ ] Coverage gates were not lowered; `node run-all.mjs` in `verify/` gives 15 of 15.
- [ ] Documents agree: FR-2.1, FR-2.3, FR-2.4, D-24 to D-26, T17, T19.
- [ ] Decide on the 10 and 50 limits and on refuse versus clamp.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
