# Database migration rules

Schema changes are made only through Flyway files in `src/main/resources/db/migration`,
named `V<number>__<description>.sql`. Never edit a migration that has been merged; add a new one.

## Backward-compatible migrations (expand, then contract)

Rolling deploys run the old and the new application version side by side (NFR-3), so every
migration must work with the previous application version.

| Change | Safe way |
|---|---|
| Add a column | Add it nullable or with a default. Never `NOT NULL` without a default in the same release |
| Rename a column or table | Add the new one, copy data, switch the code, drop the old one in a **later** release |
| Drop a column or table | Only after no running version reads it (a later release) |
| Change a column type | Add a new column, backfill, switch, drop the old one later |
| Add a constraint | Add as `NOT VALID`, then `VALIDATE CONSTRAINT` in a separate migration |
| Add an index on a large table | `CREATE INDEX CONCURRENTLY` (needs `-- flyway:executeInTransaction=false` in its own file) |

## Money

Amounts are `BIGINT` paise. Never `NUMERIC` or floating point.

## Current migrations

| Version | File | What it adds |
|---|---|---|
| V1 | `V1__baseline.sql` | Baseline and the scheduler lock table |
| V2 | `V2__catalogue.sql` | Catalogue: categories, brands, sellers, products, variants, inventory, images, search indexes |
| V3 | `V3__guest_session.sql` | Guest sessions |
| V4 | `V4__guest_cart.sql` | Guest cart: `cart` (one row per session) and `cart_item` (one row per variant). New tables only; both are deleted by `ON DELETE CASCADE` when their session or variant is deleted, so a cart can never outlive its session. A test that empties `guest_session` must use `TRUNCATE guest_session CASCADE` now |
| V5 | `V5__variant_images.sql` | Per-variant pictures (FR-1.5, D-28). No new column (`product_image.variant_id` exists since V2): recreates the `product_summary` view, same columns, so the search thumbnail is always a shared picture, and adds a partial index on `variant_id`. Safe for the previous application version |
| V6 | `V6__coupons.sql` | Coupons (T15a, D-30 to D-34): new table `coupon` (code unique without regard to case, `PERCENT` or `FLAT`, value, optional cap, minimum order value, validity window, usage limit, `used_count`) and one new nullable column `cart.coupon_id` (one coupon per cart; set to NULL if the coupon row is deleted). New table and a nullable column only, so the previous application version keeps working. A test that must clear coupons uses `DELETE FROM coupon`, not `TRUNCATE coupon CASCADE`, which would empty `cart` too |
| V7 | `V7__orders.sql` | Orders (T20, D-36 to D-43): `orders` (internal id, unique random `public_id`, session link cleared on session delete, idempotency key unique per session with request hash, contact and address columns with a six-digit PIN check, method, coupon, totals), `sub_order` (one per seller, status, `version`), `order_line` (copies of price, coupon share and return window), `payment_attempt` (a failed attempt has no order; never a card number or token) and `sub_order_status_event`. New tables only, so the previous application version keeps working. Personal data is in plain columns (not encrypted, D-42). `return_request` is added later by T33. A test that empties `guest_session` with `TRUNCATE ... CASCADE` now also empties every order table |
