# Product detail page (T14): product names in search now open the product

Base: `change/search-results-page` (PR 2, still open), which is itself based on
`feature/storefront-foundation` (PR 1, still open). This is a **stacked PR**
(PR 3 of 3): it contains only the product detail change and must be merged
after PR 1 and PR 2. Head: `change/product-detail-page`.

## Summary

This builds task T14 (FR-1.4 to FR-1.6). A product page now exists at
`/en/products/{id}` and `/hi/products/{id}`. It is rendered on the server from
`GET /api/v1/products/{id}`, so the product is in the HTML itself. It shows
images, title, brand, seller, key specifications, price with M.R.P. and % off,
stock state and the return window ("Not returnable" for a 0-day window, FR-5.3).
Variants (size and colour) are plain links carrying `?variant=ID`, so choosing
one updates price and stock without JavaScript. A sold-out variant is marked and
cannot be added to the cart. There is no cart yet (T17), so "Add to cart" is
shown disabled with a note. Product titles in search results link to the page.
The cart, pricing rules and anything on hold are not part of this change.

## Changes Made

### Documents

- `design-review.md` - new decision D-23 (server-rendered page, variant in the address, flat variant list, bad ids, disabled Add to cart, images not per variant).
- `architecture.md` - web frontend row and a paragraph after section 6.1 describe the page.
- `impl-plan.md` - T14 marked Done with its limitation; T13 note updated; test counts updated.
- `README.md` - frontend section describes the product page; decisions range now D-1 to D-23.
- `CHANGELOG.md` - Added entry for the page, Changed entry for the document check.
- `requirements.md` - not changed. FR-1.4 to FR-1.6 already say what the page does; the one gap (images per variant) is recorded in D-23 and below.
- `verification-report.md` - republished by the suite.
- `PULL_REQUEST.md` - this description.

### Frontend code

- `frontend/src/app/[locale]/products/[id]/page.tsx` (new) - async server page: checks the id, calls the API, 404 for an unknown or invalid id, plain error if the backend fails.
- `frontend/src/components/ProductDetailView.tsx` (new) - the page body, including the variant links and the disabled Add to cart.
- `frontend/src/lib/catalogue.ts` - `ProductDetail` types, `parseId`, `pickVariant`, `getProduct`.
- `frontend/src/components/ProductCard.tsx` - the title is a link to the product page in the current language (one link per card, stretched over the whole card in CSS).
- `frontend/src/app/[locale]/search/page.tsx` - removed a second copy of the 100-character keyword cut that `parseFilters` already makes.
- `frontend/messages/en.json`, `hi.json` - new `Product` strings. Hindi is a draft and needs human review (D-14).
- `frontend/src/app/globals.css` - styles for the page and the card link.

### Verification tooling

- `verify/docs/verify-docs.mjs` - the check "Limits and languages documented in README match the code" now looks for the keyword cut in `frontend/src/lib/catalogue.ts`, where it is made, instead of in the search page.
- `verify/docs/selftest.mjs` - new situation: the keyword cut in `catalogue.ts` is changed to 250 and the check must notice (39 situations, was 38).

### Tests

- `frontend/src/components/product-detail.test.tsx` (new, 25 tests), `frontend/src/test/fixtures.ts` (new), page tests in `frontend/src/app/pages.test.tsx`, and additions to `catalogue.test.ts` and `search.test.tsx`: found, variant switching, default variant, unknown variant, sold-out, all variants sold out, no variants, no size or colour, Not returnable, one-day window, no image, backend 404 / 500 / 400 / unreachable, programming error not hidden, Hindi, escaping, bad ids (`abc`, `-1`, `0`, `1.5`, `1e3`, a 20-digit number) with no call to the backend, axe checks in English and Hindi.
- `frontend/scripts/smoke.mjs` - 27 new checks (72 in total, was 45) against the stand-in backend: product text in the HTML, rupee prices, variant links and `?variant=`, sold-out variant, disabled button, escaping, Hindi and `lang=hi` reaching the backend, 404 in both languages, bad ids without a backend call, backend error, backend down.

## Test Evidence

Run with `node run-all.mjs --publish` in `verify/` on the working tree of this
branch before the commit. Logs: `verify/reports/logs/`. Result: **15 of 15 steps
passed.** Step 6 (production build) hit a OneDrive file lock once and passed on
the runner's automatic retry, unchanged. An earlier run of the same code failed
step 7 because one new smoke check was wrong (it looked for "% off" text that is
also inside the page's embedded language data); the check was corrected, not the
gate.

```text
Backend:   Tests run: 206, Failures: 0, Errors: 0, Skipped: 0
           All coverage checks have been met. (97.6% lines, 86.8% branches; gate 95% / 84%)
Frontend:  Test Files  14 passed (14)
           Tests  227 passed (227)   (was 160)
           Statements 99.62%, Branches 98.43%, Functions 100%, Lines 99.55%
           (gate 97 lines / 95 functions / 92 branches / 97 statements)
Smoke:     All smoke checks passed. (72 checks, was 45)
Scans:     npm audit: found 0 vulnerabilities; OSV: no known vulnerabilities in 130 dependencies
Documents: 39 passed, 0 failed; 9 diagrams, 0 invalid; self-test passed (39 situations)
```

The backend was not changed. After the suite, the dev servers were restarted
against the seeded backend and a real product page was fetched (see the final
report of the change for the address and what it showed).

## Known Limitations

- **Stacked PR.** PR 1 and PR 2 are not merged; merge them first, then retarget this PR to `main`.
- **FR-1.5 is partly met: images do not change with the variant.** The API returns only the product's images. The database has a `variant_id` column on `product_image`, but the API does not return it and the seed does not fill it. Price, M.R.P., discount and stock do change. Changing this needs a backend change, which was not made.
- **Add to cart is disabled for every variant** (in stock or not) because the cart is task T17. Sold-out variants say they cannot be added (FR-1.6).
- **Variants are a flat list** of size and colour combinations, not two separate pickers. This is exact for the data and needs no JavaScript.
- **Exact stock is not shown**, only "In stock", "Only a few left" (1 to 5 units) and "Out of stock", because the API does not expose it.
- **The page has no product-specific browser title** or share preview yet; the site-wide title is used.
- **A backend failure returns HTTP 200** with the plain error message, as the search page does (D-22), not a 5xx status.
- **Hindi text** is a draft and needs a native review (D-14). Product text in Hindi comes from the machine-translated seed.
- **Colour contrast** and the look on real phones are not machine-checked (T38).
- Known limits of PR 1 and PR 2 (CI never ran on GitHub, Docker not installed, rate limiting scope, payment in transaction, no "in stock only" filter) are unchanged.

## Reviewer Checklist

- [ ] Clicking a product name or picture in search opens `/en/products/{id}` (and `/hi/...` in Hindi).
- [ ] Choosing another size or colour changes the price, discount and stock, with JavaScript off too.
- [ ] A sold-out variant is marked, and Add to cart is disabled with the reason.
- [ ] A product in a category with a 0-day return window says "Not returnable".
- [ ] `/en/products/abc`, `/en/products/-1` and an unknown id show the localised "Page not found".
- [ ] Prices use `formatPaise` only; all text is escaped.
- [ ] Coverage gates were not lowered; `node run-all.mjs` in `verify/` gives 15 of 15.
- [ ] Documents agree: FR-1.4 to FR-1.6, D-23, T14.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
