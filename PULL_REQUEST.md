# Per-variant pictures and the cart item count in the header

Base: `change/guest-cart` (PR 4, still open), which is based on
`change/product-detail-page` (PR 3), which is based on
`change/search-results-page` (PR 2), which is based on
`feature/storefront-foundation` (PR 1). All are still open and none is merged.
This is a **stacked PR** (PR 5): it contains only this change and must be merged
after PRs 1 to 4. Head: `change/variant-images-cart-count`.

## Summary

Two small fixes, one change.

1. **Pictures follow the chosen variant (completes FR-1.5, D-28).**
   `GET /api/v1/products/{id}` now returns every picture with a `variantId`
   (`null` = shared by all variants). The product page shows the chosen variant's
   own pictures and falls back to the shared ones when it has none; it never shows
   another variant's. The seed gives each variant of a product sold in more than one
   colour two pictures of its own (1,597 of the 2,490 variants); the importer reads an
   optional `images` column in `variants.tsv` with the same validation and the same
   file, line and column errors. Migration V5 keeps the search thumbnail a shared
   picture. While there: a cart line could show *another* variant's picture when its
   own variant had none; it now picks only its own or a shared one.
2. **Item count in the header (FR-2.11, D-27).** The Cart link shows the number of
   items, counted as the **sum of quantities**, in English and Hindi, with the accessible
   name "Cart, 3 items" / "कार्ट, 3 वस्तुएँ". It is read in the browser after the page loads
   (the pages stay built ahead of time; the layout keeps `revalidate = 86400` and the
   server HTML always says just "Cart"). The browser first asks `GET /api/v1/session`
   (which never creates a session): a guest with no session sees no number, costs no cart
   request and gets no session or cookie. A small shared store in `src/lib/cart.ts` is
   updated by every successful add, change, remove and cart read, so the number changes
   without a reload. If the cart cannot be read, the number is left out and the header keeps
   working.
3. **Tab titles (D-29).** The cart page is titled "Your cart" / "आपका कार्ट" and the product
   page with the product's name (escaped), each followed by the site name. This was cheap:
   the cart title needs no data and the product page is already rendered on every request,
   so no cached page became uncached.

## Changes Made

### Documents

- `requirements.md` - FR-1.5 now says which pictures a variant shows; new FR-2.11 (header count).
- `design-review.md` - new decisions D-27 (count = sum of quantities, read in the browser, session asked first), D-28 (picture shape, fallback, seed, importer column, V5, cart fix) and D-29 (tab titles); D-23 and D-26 now point to the decisions that replace their picture and header-count sentences.
- `architecture.md` - product page paragraph, new header-count paragraph, web frontend row.
- `impl-plan.md` - T14 (FR-1.5 fully met), T19 (header count), test counts.
- `README.md` - product page bullet, cart bullet, the `variantId` field, the `images` column of `variants.tsv`, number of decisions (D-1 to D-29).
- `backend/docs/migrations.md` - V5.
- `CHANGELOG.md` - Added and Changed.
- `code-review.md` - not changed (no review findings were fixed).
- `verification-report.md` - republished by the suite.
- `PULL_REQUEST.md` - this description.

### Backend code

- `backend/src/main/resources/db/migration/V5__variant_images.sql` (new) - recreates the `product_summary` view (same columns) so its thumbnail uses shared pictures only, and adds a partial index on `product_image.variant_id`. No new column: `variant_id` has existed since V2. V2 to V4 are untouched.
- `ProductDetailResponse.java`, `ProductDetailRepository.java` - `Image` has `variantId`.
- `CatalogueImporter.java` - optional `images` column in `variants.tsv` (same checks as products: valid address, at most 10), replaced as a set per variant, alt text "Title - Colour Size - image n".
- `CartRepository.java` - a line's picture is its own variant's or a shared one, never another variant's.
- `backend/tools/GenerateSeed.java` and `backend/src/main/resources/seed/variants.tsv` - regenerated deterministically (products and translations files are byte-identical; counts stay 504 products, 2,490 variants, 504 translations).

### Frontend code

- `src/lib/catalogue.ts` - `ProductImage` with `variantId`, `imagesForVariant`; `ProductDetailView.tsx` uses it.
- `src/lib/cart.ts` - the shared count store (`getCartCount`, `subscribeToCartCount`, `refreshCartCount`, `resetCartCount`); every successful cart answer publishes the count.
- `src/components/CartLink.tsx` (new), `Header.tsx`, `messages/en.json`, `messages/hi.json`, `globals.css` - the count and its accessible name.
- `src/app/[locale]/cart/page.tsx`, `src/app/[locale]/products/[id]/page.tsx` - `generateMetadata`.

### Tests

- Backend (249 tests, was 241): `ProductDetailIT` (every picture names its variant, shared first, none for a variant without pictures, search thumbnail still shared), `CartIT` (own picture or shared, never another variant's), `CatalogueImporterIT` (seed: every multi-colour variant has its own pictures, one picture set per colour, one-colour products have none, thumbnails shared), `CatalogueImportValidationIT` (bad address with file, line and column, more than 10, saved and replaced as a set, optional column), `CatalogueFixture`.
- Frontend (324 tests in 17 files, was 284): `cart.test.ts` (count store: guest, session, both failures, kept after a failed refresh, follows add/change/remove/read, refusal leaves it, older answer cannot overwrite newer, listeners), `cart-link.test.tsx` (new: "Cart, 3 items", singular, Hindi, guest creates nothing and asks nothing but the session, empty, network and server failure, updates after add from the product page, change and remove, failed add, server HTML is plain "Cart", axe in English and Hindi), `product-detail.test.tsx` (own pictures, default variant, fallback, older API, placeholder, axe in Hindi), `catalogue.test.ts`, `pages.test.tsx` (tab titles in both languages, escaping, no backend call for a bad id, backend failure).
- `frontend/scripts/smoke.mjs` - 97 checks (was 86): stand-in backend returns per-variant pictures and `GET /api/v1/session`; checks the right pictures per `?variant=`, the fallback, tab titles in both languages and the escaped title, no count in the shared HTML, and that asking for the session creates nothing.

## Test Evidence

Run with `node run-all.mjs --publish` in `verify/` on the working tree of this
branch before the commit (dev servers stopped first, ports 8080 and 3100 confirmed
free). Logs: `verify/reports/logs/`. Result: **15 of 15 steps passed.**

```text
Backend:   Tests run: 249, Failures: 0, Errors: 0, Skipped: 0   (was 241)
           All coverage checks have been met. (97.7% lines, 87.7% branches; gate 95% / 84%)
Frontend:  Test Files  17 passed (17)
           Tests  324 passed (324)   (was 284)
           Statements 99.76%, Branches 98.62%, Functions 100%, Lines 99.72%
           (gate 97 lines / 95 functions / 92 branches / 97 statements)
Smoke:     All smoke checks passed. (97 checks, was 86)
Scans:     npm audit: found 0 vulnerabilities; OSV: no known vulnerabilities in 130 dependencies
Documents: 39 checks passed, 0 failed; 9 diagrams, 0 invalid; self-test passed (41 situations)
```

No coverage gate was lowered and no check or self-test was changed.

After the suite the dev backend and frontend were restarted and used live (real
backend, real `/api` proxy on port 3100):

- Product 1 (a kurta in three colours): `?variant=3` renders the "Blue" pictures, `?variant=1` the "White" ones and `?variant=2` the "Maroon" ones; the tab title is the product name followed by "| Storefront"; `/hi/cart` is titled "आपका कार्ट | Storefront".
- `GET /api/v1/session` without a cookie answers `{"active":false}` and sets no cookie; a cart read without a session is refused (401), so nothing is created by looking.
- After creating a session, adding variant 3 twice gave `itemCount` 2, adding variant 1 gave 3, setting variant 3 to 4 gave 5, removing variant 1 gave 4 (sum of quantities), and the cart line for variant 3 showed its own Blue picture.

## Known Limitations

- **Stacked PR.** PRs 1 to 4 are not merged; merge them first, then retarget this PR to `main`.
- **The header count in a real browser was not seen.** Without a browser I could check the API through the real proxy and the component in jsdom (including server HTML, axe, Hindi and failures), not the rendered badge on screen, hydration in a real browser, or its colour contrast (T38).
- **The count is read once per full page load, and after each change made in this tab.** A second open tab shows the new number only after its own reload or its own change.
- **A guest with no session costs one extra read per full page load** (`GET /api/v1/session`); a visitor with a session costs two.
- **The seed repeats a picture for each size of a colour** (one row per variant, the same address). The product API response is therefore larger for multi-colour products (about 27 picture rows for a 12-variant product). Sorting and de-duplicating by colour is possible later; the real catalogue decides which variants really have their own pictures.
- **Picture order in the API** is by position, so shared and variant pictures are interleaved; the page filters by variant, so this is invisible on the page.
- **The cart line shows only the first picture** of its variant (as before for the product).
- A re-import of `products.tsv` without `variants.tsv` having an `images` column removes variant pictures (pictures are replaced as a set).
- Tab titles are not set for the search page (not asked for).
- **Hindi text** (the new "Cart, N items" wording) is a draft and needs a native review (D-14).
- **Pricing is still on hold** (T15, T15a): no totals, delivery charge, discount or coupon. The 10 per line and 50 per cart limits remain guesses for the owner to confirm (D-24).
- CI has not run on GitHub yet and Docker is not installed (as in PRs 1 to 4). `npm audit` for the verification tooling reports 4 low-severity findings; the gate is moderate or worse and it passes.

## Reviewer Checklist

- [ ] On a product with several colours (for example `/en/products/1`), choosing another colour changes the pictures; a variant without pictures of its own shows the shared ones.
- [ ] `GET /api/v1/products/1` lists each picture with a `variantId` (`null` for shared).
- [ ] A first-time visitor sees "Cart" with no number, and the browser gets no cookie; after adding an item the link reads "Cart, 1 item" with no reload; after removing it, "Cart" again.
- [ ] In Hindi the link reads "कार्ट, N वस्तुएँ" and a screen reader announces the count once.
- [ ] Stop the backend: the header still renders, with no number.
- [ ] `/en/cart`, `/hi/cart` and a product page have a browser tab title.
- [ ] Coverage gates were not lowered; `node run-all.mjs` in `verify/` gives 15 of 15.
- [ ] Documents agree: FR-1.5, FR-2.11, D-27 to D-29, T14, T19, migration V5.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
