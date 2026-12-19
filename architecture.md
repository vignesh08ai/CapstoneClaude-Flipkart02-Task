# High-Level Architecture

Based on `requirements.md`. Covers catalogue/search, cart/checkout, order tracking, cancellations/returns for customers on web and mobile web.

## 1. Recommendation Summary

**A modular monolith (single deployable backend) with a relational database, a separate React web frontend, and a simulated payment/fulfilment adapter layer.**

Why, given the requirements:

- **Scale is small (100 concurrent users).** Microservices would add network hops, distributed transactions and operational cost with no benefit.
- **Atomic inventory deduction (FR-3.3, NFR-2)** is easiest and safest as a single ACID transaction in one database. Splitting inventory and orders across services would force sagas.
- **99.9% availability (NFR-3)** is met with two stateless app instances behind a load balancer plus a managed database with failover.
- **Modules with clear boundaries** (catalogue, cart, orders, ...) keep the option to extract services later.

## 2. Technology Choices

| Layer | Choice | Rationale |
|---|---|---|
| Frontend | React + TypeScript on **Next.js** (server-side rendering for catalogue/product pages), responsive CSS, **`next-intl`** (D-16; chosen over `react-i18next` because it supports server-rendered pages and language-prefixed URLs natively) | Responsive web/mobile web (NFR-6), English/Hindi (NFR-7), SEO and fast first paint for product pages (NFR-1), strong accessibility tooling for WCAG 2.1 AA (NFR-5) |
| Backend | **Java 21 + Spring Boot** (decided in design review) | Mature transaction management, validation, security |
| API style | REST over HTTPS, JSON, OpenAPI spec | Simple, well tooled |
| Database | PostgreSQL | ACID transactions, row-level locking, `pg_trgm` trigram indexes for search, JSONB for specs |
| Search | PostgreSQL substring matching on `pg_trgm` GIN indexes: every typed word must appear in the title, brand, description or any translated title (decision D-15) | Handles partial words ("shoe" finds "Shoes") and Hindi without a stemmer. Measured p95 114 ms on 504 products. Move to OpenSearch only if catalogue/traffic grows |
| Cache (optional, later) | Redis, only if load tests show a need (task T12) | Not part of the first release (D-17). Guest sessions and carts live in PostgreSQL, so Redis is never the only copy of any data and is not an availability dependency |
| Object storage / CDN | S3-compatible bucket + CDN | Product images, fast page loads (NFR-1) |
| Background jobs | In-process scheduler (Spring `@Scheduled`) guarded by a **distributed lock (ShedLock on PostgreSQL)** | Simulated status progression. The lock stops two app instances from running the same job twice |
| Hosting | **AWS, Mumbai region (ap-south-1)**: containers on ECS Fargate, RDS PostgreSQL Multi-AZ, S3 + CloudFront (ElastiCache Redis only if a cache is added later) | 99.9% availability, backups (NFR-3, NFR-4) |
| Observability | Structured logs, Prometheus/Grafana or cloud equivalent, health endpoints | Operability |
| CI/CD | GitHub Actions or equivalent, with automated tests and container build | Repeatable delivery |

## 3. System Context and Component Diagram

```mermaid
flowchart TB
    subgraph Client
        B[Browser: desktop / mobile web<br/>React SPA, EN + HI]
    end

    CDN[CDN + Object Storage<br/>images, static assets]
    LB[Load Balancer / API Gateway<br/>TLS termination, rate limiting]

    subgraph Backend["Backend: modular monolith (2+ stateless instances)"]
        API[REST API layer<br/>auth, validation, error handling]
        CAT[Catalogue & Search module]
        CART[Cart module]
        CHK[Checkout & Order module]
        INV[Inventory module]
        PAY[Payment adapter<br/>mock UPI / Card / COD]
        TRK[Order Tracking module]
        RET[Cancellation & Returns module]
        ID[Identity & Guest Session module]
        JOB[Scheduler / Simulator<br/>status progression]
    end

    DB[(PostgreSQL<br/>primary + standby)]
    REDIS[(Redis<br/>optional cache, later)]
    OBJ[(Object storage)]

    B --> CDN
    B --> LB --> API
    API --> CAT & CART & CHK & TRK & RET & ID
    CHK --> INV
    CHK --> PAY
    RET --> INV
    RET --> PAY
    JOB --> TRK
    CAT & CART & CHK & INV & TRK & RET & ID --> DB
    CAT -.-> REDIS
    CDN --- OBJ
```

## 4. Key Components and Responsibilities

| Component | Responsibilities | Requirements |
|---|---|---|
| **Web frontend** | Search/filter UI (server-rendered results, T13), product page with variant selector (server-rendered, T14), cart page with % off, coupon box, per-shipment delivery charge and price details, and header item count (browser-rendered, T17, T19), home page with category links and product sections (rendered per request, answers reused for 5 minutes, D-44), checkout form and order confirmation (browser-rendered, T25, D-45), order timeline, return/cancel screens; language switch (EN/HI), INR formatting, accessible and responsive layout; polls order status every <= 30 s | FR-1.x to FR-5.x, NFR-5, 6, 7 |
| **CDN / object storage** | Serves product images and static bundles | NFR-1 |
| **Load balancer / gateway** | TLS termination (HTTPS only), routing, health checks, basic rate limiting | NFR-3, NFR-8 |
| **API layer** | Request validation, authentication/guest-session resolution, error mapping, idempotency-key handling, OpenAPI contract | FR-3.6, NFR-8, NFR-9 |
| **Guest session** | **No registration or login (D-17).** Creates a guest session on first visit: a random 256-bit token in an httpOnly, Secure, SameSite cookie, stored only as a hash in PostgreSQL, expiring after 30 days of inactivity. The session owns the cart and the orders placed from it. CSRF protection for state-changing requests. Whenever a visit renews the session the cookie is sent again, so the browser's copy lasts as long as the server's. Starting a session is rate limited per client address (default 20 a minute, `429 RATE_LIMITED` with `Retry-After`). Guest order lookup (order ID + phone/email) with rate limiting and a generic "not found" response so order IDs cannot be probed. Also authenticates internal callers (service token) for the status-event endpoint, which is never exposed publicly | FR-2.3, FR-4.1, NFR-8 |
| **Catalogue & search** | Products, variants, categories, brands, sellers, ratings; keyword search and combined filters (category, price, brand, rating); sorting and pagination | FR-1.1 to FR-1.6 |
| **Cart** | Add/update/remove lines; limit quantity to stock and to 10 per line (50 lines per cart, D-24); a refused change leaves the cart as it was (D-25). Every answer carries the priced breakdown from the pricing service (T15, T15a): lines, one shipment per seller and the totals; the applied coupon is stored on the cart (`cart.coupon_id`, one per cart) and `POST` and `DELETE /api/v1/cart/coupon` apply and remove it. The cart belongs to a guest session and persists in PostgreSQL (`cart`, `cart_item`); it is removed with the session after 30 days of inactivity, by the database's cascade, with no expiry of its own. It does not reserve stock | FR-2.x |
| **Pricing (inside Cart/Checkout)** | **Built (T15, T15a), package `com.storefront.pricing`.** Single calculation used by cart and checkout: `Pricing.price` is pure integer-paise arithmetic with no database, clock or framework. Product discount (MRP vs selling price, % off rounded to the nearest whole percent), one coupon (percent with an optional cap, or flat; never more than the items value), coupon shared across lines in proportion to line value with the largest-remainder method so shares always add up exactly (`Discounts.allocate`, D-30), one shipment per seller, delivery ₹40 per shipment free at ₹500 or more after the coupon share, no fee for COD. `CouponRules.check` decides whether a coupon may be used now (window, usage limit, minimum order value) and runs on apply and on **every** read and change of the cart, so a coupon that stops qualifying is shown as not applied, with the reason, and is not charged (D-31). Applying never changes `used_count`; it is raised only inside the order transaction at placement (T23), which re-validates the coupon first and raises the count with one conditional UPDATE (built, D-32, D-40). Applying is rate limited per client address (D-33). Sample coupons come with the sample catalogue (D-34) | FR-2.2, FR-2.5 to 2.10 |
| **Inventory** | **Built (T21), package `com.storefront.inventory`.** Stock per variant. `InventoryService.deduct` takes all the stock of an order or none: one conditional `UPDATE ... WHERE available >= n` per variant, in ascending variant id so racing orders cannot deadlock, `CHECK (available >= 0)` as the last defence, and it refuses to run outside a transaction so a deduction can never outlive a failed order. It names every short variant (`InsufficientStockException`). `restore` gives stock back (cancellation, T31). Prevents overselling | FR-3.3, FR-3.4, FR-5.1, NFR-2 |
| **Checkout & Order** | **Built (T20, T23, T24), package `com.storefront.order`.** `POST /api/v1/orders` validates the guest's details (name, phone, email, address with a six-digit PIN not starting with 0) and places the order from the cart in **one transaction** (D-4, D-41): lock the cart, replay or refuse a repeated `Idempotency-Key`, price the cart with the cart's own pricing run and compare with the total the customer saw (`409 PRICE_CHANGED`), re-check the coupon and raise its use count with one conditional UPDATE, deduct stock, take the payment, split into one **sub-order per seller** with lines that copy price, coupon share and return window, write the first `PLACED` status event, empty the cart. Any failure rolls everything back. `GET /api/v1/orders/{id}` returns an order to the session that placed it only (NFR-8b). Order numbers are random (D-36). Placing is rate limited per client address (D-41) | FR-3.x, FR-4.2, FR-5.2 |
| **Payment adapter (mock)** | **Built (T22), package `com.storefront.payment`.** `PaymentGateway` (`authorize`, `capture`, `voidAuthorization`, `refund`) is the interface a real gateway would use; `MockPaymentGateway` chooses the outcome of a UPI or card payment from a test token (`tok_success`, `tok_declined`, `tok_insufficient_funds`, `tok_timeout`, `tok_slow`; anything else is refused) and never sees card data. `PaymentService` adds the 3 s time limit, captures after authorising, voids on failure, and treats COD as pending payment with no fee (D-38) | FR-3.2, FR-3.5, FR-5.4 |
| **Order tracking** | Sub-order state machine (Placed → Packed → Shipped → Out for Delivery → Delivered, plus Cancelled and return states); stores timestamped history; rejects invalid transitions using optimistic locking (`version` column) so a cancel and a "Shipped" event cannot both win; internal authenticated endpoint to push status events | FR-4.x |
| **Cancellation & returns** | Cancel a sub-order when status is Placed/Packed; return request per order line within the line's category window; refund via payment adapter; return window config per category | FR-5.x |
| **Scheduler / simulator** | Advances simulated sub-orders through statuses (runs under a distributed lock) | FR-4.4 |
| **PostgreSQL** | System of record for all domain data; transactions, constraints, backups | NFR-2, NFR-4 |
| **Redis (optional, later)** | Not deployed in the first release. If added (T12) it caches hot catalogue queries and holds rate-limit counters only; it can be lost without losing data, and the system must work without it | NFR-1 |

## 5. Data Model (core entities)

```mermaid
erDiagram
    CATEGORY ||--o{ PRODUCT : contains
    CATEGORY { int id string name int return_window_days }
    BRAND ||--o{ PRODUCT : makes
    SELLER ||--o{ PRODUCT : sells
    PRODUCT ||--o{ VARIANT : has
    PRODUCT ||--o{ PRODUCT_TRANSLATION : localised_by
    PRODUCT { int id string title text description jsonb specs numeric avg_rating int rating_count }
    PRODUCT_TRANSLATION { int product_id string locale string title text description }
    VARIANT ||--|| INVENTORY : tracks
    VARIANT { int id string size string colour bigint mrp_paise bigint price_paise string sku }
    COUPON ||--o{ ORDER : applied_to
    COUPON { string code string type bigint value bigint max_discount_paise bigint min_order_paise timestamp valid_from timestamp valid_to int usage_limit int used_count }
    COUPON ||--o{ CART : applied_on
    INVENTORY { int variant_id int available int version }
    GUEST_SESSION ||--o{ ORDER : placed_in
    GUEST_SESSION ||--o| CART : owns
    GUEST_SESSION { uuid id string token_hash timestamp created_at timestamp last_seen_at timestamp expires_at }
    CART ||--o{ CART_ITEM : has
    CART_ITEM }o--|| VARIANT : refers
    CART { uuid session_id timestamp created_at timestamp updated_at }
    CART_ITEM { uuid session_id bigint variant_id int quantity timestamp added_at timestamp updated_at }
    ORDER ||--o{ SUB_ORDER : split_by_seller
    ORDER ||--o{ PAYMENT_ATTEMPT : attempts
    SUB_ORDER ||--o{ ORDER_LINE : contains
    SUB_ORDER ||--o{ SUB_ORDER_STATUS_EVENT : history
    ORDER_LINE }o--|| VARIANT : refers
    ORDER_LINE ||--o{ RETURN_REQUEST : may_have
    SELLER ||--o{ SUB_ORDER : fulfils
    ORDER { bigint id string public_id uuid guest_session_id string contact_name string contact_phone string contact_email string address_pin bigint total_paise string idempotency_key string request_hash }
    SUB_ORDER { bigint id bigint order_id int seller_id string status int version timestamp delivered_at bigint total_paise }
    ORDER_LINE { bigint id int variant_id int quantity bigint unit_price_paise bigint coupon_share_paise int return_window_days }
    PAYMENT_ATTEMPT { bigint id bigint order_id string method string state bigint amount_paise string reference }
    RETURN_REQUEST { uuid id int qty string reason string state bigint refund_paise }
```

Notes:

- `CATEGORY.return_window_days` is the per-category configurable return window (FR-5.2). It is **copied onto the order line at placement**, so later configuration changes do not alter the window for existing orders.
- Money is stored as integer **paise** (`bigint`), never floating point. Currency is INR only.
- `ORDER.idempotency_key` is unique per guest session (a unique index), and `request_hash` stores a hash of the request. Reusing a key with a different payload returns an error instead of a stale order (FR-3.6, D-41).
- The order's id is an internal number that is never exposed; customers use `public_id`, `SF-` and 12 random characters (D-36). The link to the guest session is cleared, not deleted, when the session is deleted, so an order outlives its cookie (D-43). The table is named `orders` because `order` is a reserved word.
- `ORDER.address` is a snapshot, so later address edits do not change past orders.
- Prices, the coupon share and the return window are copied onto order lines at placement, with the title, SKU, size, colour and picture, so a placed order never changes when the catalogue does (D-40, D-43).
- **Status lives on `SUB_ORDER`.** The customer sees one order with one timeline per seller shipment.
- A `PAYMENT_ATTEMPT` row exists per attempt, so a failed UPI attempt followed by a card retry is two rows. A successful attempt belongs to its order; a failed one has no order (the order was never placed, FR-3.5) and holds only the method, reason and amount, never personal data or a token (D-38, D-43). Nothing in the schema can hold a card number.
- `SUB_ORDER_STATUS_EVENT` holds the status history of a shipment; the first row, `PLACED`, is written when the order is placed. The `RETURN_REQUEST` table is added by T33.
- **Returns are per order line** with a quantity, because one order can mix categories with different return windows.
- `SUB_ORDER.version` is used for optimistic locking on every status change.
- Ratings (`avg_rating`, `rating_count`) are **seeded or imported data**. Writing reviews is not in the requirements, so there is no review entity.
- `PRODUCT_TRANSLATION` holds Hindi titles and descriptions, with English as the fallback when a translation is missing (NFR-7).

## 6. Key Data Flows

### 6.1 Search and browse

```mermaid
sequenceDiagram
    participant U as Browser
    participant A as API
    participant D as PostgreSQL
    U->>A: GET /products?q=shoes&brand=X&price=500-2000&rating=4
    A->>D: trigram keyword match + filters
    D-->>A: matching products, one page
    A->>D: facet counts (categories, brands, price range)
    D-->>A: counts
    A-->>U: results, facets, pagination
```

The results page is rendered on the server (T13): the Next.js server calls this endpoint directly, so products are in the HTML without JavaScript. Filters and sorting are a plain GET form, and every choice (including price in whole rupees and a 1-based page number) lives in the page address; the page converts rupees to paise and drops any value the API would reject. If the API cannot be reached the page shows a plain-language error with a retry link instead of failing (decision D-22).

The product page (T14) is rendered the same way from `GET /api/v1/products/{id}`: `/[locale]/products/[id]`. The chosen variant is the `variant` parameter of the address and each variant is a plain link, so price, discount and stock change without JavaScript (decision D-23). Price and stock come from the chosen variant; pictures follow the variant: the API returns every picture with a `variantId` (`null` when shared by all variants) and the page shows the chosen variant's own pictures, or the shared ones when it has none (decision D-28). The browser tab shows the product name (D-29). A variant with no stock is marked and Add to cart is enabled for an in-stock variant and disabled, with the reason, for a sold-out one (T17, FR-1.6). A product with a return window of 0 days shows "Not returnable" (FR-5.3). An id that is not a positive whole number, or one the API does not know, shows the localised not-found page; a failing API shows a plain error with a retry link.

The cart (T17) is read and changed from the browser through `/api/v1/cart` (decision D-26): the cart belongs to the visitor's session cookie, so the page is not rendered on the server. Adding is one SQL statement (`INSERT ... ON CONFLICT DO UPDATE ... WHERE` the new quantity is within stock and the line limit), so two overlapping adds to one line queue on the row and cannot pass the stock or create a second line. A refused change returns 409 or 422 and changes nothing (D-25). Every cart answer is priced again from the database (T15, T15a): `GET /api/v1/cart` and every change return the lines (unit price, M.R.P., % off, quantity x price, coupon share), one shipment per seller (items value, coupon share, delivery charge, total) and the totals, all in paise. The coupon is checked again each time, so one that has expired, been used up or no longer meets its minimum order value comes back as `applied: false` with a reason and takes nothing off (D-31). The page groups lines by seller shipment, shows each shipment's delivery charge or "Free delivery", a coupon box (apply, remove, plain reasons, live-region announcements) and the price details; it only formats the amounts it is given (`formatPaise`) and never adds money itself (D-35).

The Cart link in the header shows the number of items (decision D-27). The pages are built ahead of time and shared by every visitor, so the HTML only ever says "Cart": after the page loads, the browser asks `GET /api/v1/session` (which never creates a session) and, only when a session exists, `GET /api/v1/cart`; a small shared store in `src/lib/cart.ts` is updated by every add, change and remove, so the number changes without a reload. A failing call hides the number and never the header.

The home page (`/[locale]`, decision D-44) is rendered when a visitor asks, on the server, from the same `GET /api/v1/products`. One request asks for the 50 best rated in-stock products (`sort=rating`): the first 8 are "Top rated" and the 8 with the highest percentage off are "Biggest deals". Another asks for the 8 newest in-stock products (`sort=newest`). The cards are the same as on the search page. The 7 category links are fixed and need no backend. Next.js's data cache keeps each answer for 5 minutes (prices and stock on the home cards can be that old; a failed answer is never kept). The page is not built ahead of time, so `next build` never needs the backend, and when the backend cannot be reached the page still renders with the categories and a plain message with a retry link.

There is no other cache in the first release. If load tests ever show a need (task T12), a Redis cache for hot queries can be added in front of the database without changing this flow.

### 6.2 Checkout with atomic inventory deduction

```mermaid
sequenceDiagram
    participant U as Browser
    participant A as API
    participant O as Order module
    participant I as Inventory
    participant P as Payment (mock)
    participant D as PostgreSQL
    U->>A: POST /orders (details, payment, expected total, Idempotency-Key)
    A->>O: placeOrder
    O->>D: BEGIN, lock the cart row (FOR UPDATE)
    O->>D: look up the idempotency key
    alt same key and same request
        O-->>U: 200 the original order, nothing changes
    else same key, different request
        O-->>U: 409 IDEMPOTENCY_KEY_REUSED
    end
    O->>O: price the cart (same function as the cart screen), check the coupon
    alt coupon no longer valid
        O->>D: ROLLBACK
        O-->>U: 422 COUPON_*
    else total differs from the one shown
        O->>D: ROLLBACK
        O-->>U: 409 PRICE_CHANGED with the current total
    end
    O->>D: UPDATE coupon SET used_count = used_count + 1 WHERE used_count < usage_limit
    O->>I: deduct stock per line (ordered by variant id)
    I->>D: UPDATE inventory SET available = available - n<br/>WHERE variant_id=? AND available >= n
    alt any row not updated
        O->>D: ROLLBACK
        O->>D: lower or remove the short cart lines (own transaction)
        O-->>U: 409 INSUFFICIENT_STOCK, lines listed, cart adjusted
    else all deducted
        O->>D: insert the order row
        O->>P: authorize and capture (UPI/Card) or record COD as pending, 3 s limit
        alt payment fails or times out
            O->>D: ROLLBACK (stock and coupon use restored)
            O->>D: record the failed attempt, no order, no personal data
            O-->>U: 402 payment failed, retry or choose another method
        else success
            O->>D: insert payment, sub-orders (one per seller), lines, PLACED events, empty the cart
            alt COMMIT fails
                O->>P: void authorization
                O-->>U: 500 ORDER_NOT_SAVED, retry with the same Idempotency-Key
            else COMMIT ok
                O-->>U: 201 order number + confirmation
            end
        end
    end
```

The conditional `UPDATE ... WHERE available >= n` makes the deduction atomic without explicit locks, so two concurrent buyers cannot both take the last unit. Lines are processed in a fixed order (by variant id) to avoid deadlocks. Every transaction takes its locks in the same order, cart row, coupon row, then stock rows, and the cart-row lock also makes two placements from one cart take turns (D-41). All of this is built and tested, including 24 buyers racing for 5 units and 20 for the last unit, in `OrderSafetyIT`.

**Constraint of the single-transaction design (decision D-4).** The payment call happens while the transaction holds row locks on the inventory rows. This is safe only because the payment adapter is a local mock that answers in milliseconds, and the call has a hard 3 s timeout. **Before a real gateway is integrated, this flow must be redesigned** to reserve stock with an expiry, take payment outside the transaction, then confirm (with a job to release expired reservations). Skipping that step would hold locks during network calls and make popular items a bottleneck.

### 6.3 Order status progression and tracking

```mermaid
sequenceDiagram
    participant S as Scheduler / internal API
    participant T as Tracking module
    participant D as PostgreSQL
    participant U as Browser
    S->>T: event(orderId, nextStatus)
    T->>D: validate transition, insert status event, update order
    loop every <= 30 s
        U->>T: GET /orders/{id}
        T-->>U: current status + timeline
    end
```

### 6.4 Cancellation and return

```mermaid
sequenceDiagram
    participant U as Browser
    participant R as Returns module
    participant I as Inventory
    participant P as Payment (mock)
    participant D as PostgreSQL
    U->>R: cancel sub-order / request return for order line
    R->>D: load sub-order, line and its stored return window
    alt cancel and status in (Placed, Packed)
        R->>D: UPDATE sub_order SET status=Cancelled WHERE id=? AND version=? (optimistic lock)
        R->>I: restore stock
        R->>P: refund (if prepaid)
    else return and now <= delivered_at + line.return_window_days
        R->>D: create return request (line, qty), status = Requested
        R->>P: refund when the return is marked Received
    else not eligible
        R-->>U: 422 with reason and window
    end
```

If the optimistic-lock update fails because the sub-order moved to Shipped first, the cancel is refused with "order already shipped".

## 7. State Machines

Sub-order status (one per seller shipment):

```mermaid
stateDiagram-v2
    [*] --> Placed
    Placed --> Packed
    Placed --> Cancelled
    Packed --> Shipped
    Packed --> Cancelled
    Shipped --> OutForDelivery
    OutForDelivery --> Delivered
    OutForDelivery --> DeliveryFailed
    DeliveryFailed --> OutForDelivery
    DeliveryFailed --> Cancelled
    Delivered --> [*]
    Cancelled --> [*]
```

Return request status (one per order line, separate from the sub-order status):

```mermaid
stateDiagram-v2
    [*] --> Requested
    Requested --> Approved
    Requested --> Rejected
    Approved --> Received
    Received --> Refunded
    Rejected --> [*]
    Refunded --> [*]
```

The customer-facing order status is derived from its sub-orders (for example "Partially delivered"). Keeping returns in their own state machine means a delivered sub-order stays Delivered while one of its lines is being returned.

## 8. Non-Functional Approach

| NFR | How the architecture addresses it |
|---|---|
| NFR-1 Performance | Indexed Postgres queries and trigram indexes, CDN for images, pagination; load test at 100 users with headroom (e.g. 3x) |
| NFR-2 Integrity | Single-database ACID transactions, conditional stock update, unique idempotency key, `CHECK (available >= 0)` constraint as a last line of defence. **Built and tested under real concurrency** (T21 to T24): racing buyers never oversell, sold plus remaining always equals the starting stock, payment failures leave stock and coupon use unchanged, a double submit makes one order |
| NFR-3 Availability | At least 2 stateless app instances across zones behind a load balancer, health checks, rolling deploys, Multi-AZ managed PostgreSQL with automatic failover. Database migrations must be backward compatible (expand, then contract) so rolling deploys cause no downtime. 99.9% allows about 43 minutes of downtime a month |
| NFR-4 Durability | Automated daily backups plus point-in-time recovery, tested restores. Targets: **RPO <= 5 minutes, RTO <= 1 hour**. All data, including guest sessions and carts, is in PostgreSQL and covered by the backups |
| NFR-5 Accessibility | Semantic HTML, keyboard navigation, ARIA for the status timeline and filters, colour contrast checks, automated axe tests in CI plus manual audit |
| NFR-6 Responsive | Mobile-first CSS, breakpoints for phone/tablet/desktop |
| NFR-7 Localisation | i18n resource bundles (en, hi), `Intl.NumberFormat('en-IN')` for ₹, PIN code validation (6 digits), UTF-8 end to end |
| NFR-8 Security: transport and input | HTTPS only, parameterised queries, server-side input validation, API documentation endpoints off unless switched on for development. Full security headers and a security scan are task T37 |
| NFR-8a Security: guest session | Random 256-bit token stored only as a hash, `__Host-sid` cookie that is HttpOnly, Secure and SameSite=Lax, 30-day expiry renewed at most once an hour with the cookie re-sent on renewal, CSRF token required on every state-changing request, session created only when first needed, session creation rate limited per client address (D-18), coupon attempts rate limited per client address (D-33) |
| NFR-8b Security: access control | A session can only reach its own cart and orders (built for carts and for placing and reading orders: another session gets the same "not found" as for an order that does not exist, order numbers are random, D-36, D-45); guest order lookup needs order ID plus phone or email, answers "not found" in the same way for every miss, and will be rate limited (T29, T37). The internal status-event endpoint requires a service credential and is not routable from the internet |
| NFR-8c Security: data protection | Phone, email and address are personal data: they are kept out of logs (**built and tested**, D-42), the database should be encrypted at rest (**not built**: the data sits in plain columns until the managed database's encrypted storage, T35, and any column encryption, T37, exist; recorded as a known gap in D-42) and a retention job anonymises them (not built, D-11). No card data is stored: the system never receives it, the payment carries only a test token, and no column could hold it (D-38). Secrets come from a secrets manager, never from code (T37) |
| NFR-8d Security: assurance | Dependency vulnerability check in CI (`npm audit`) and weekly Dependabot updates; coverage gates; an audit log of order, cancel, return and refund actions and an OWASP ZAP scan before release (T37) |
| NFR-9 Usability | Every error has the same body (`code`, `message`, `correlationId`, optional `fieldErrors`), plus loading and empty states |

## 9. Deployment View

```mermaid
flowchart LR
    Dev[CI/CD pipeline] --> Reg[Container registry]
    Reg --> App1[App instance 1<br/>zone A]
    Reg --> App2[App instance 2<br/>zone B]
    LB2[Load balancer] --> App1 & App2
    App1 & App2 --> PG[(PostgreSQL primary<br/>zone A)]
    PG -. replication .-> PGS[(Standby<br/>zone B)]
```

Environments: local (Docker Compose), test, production.

## 10. Risks and Trade-offs

| Risk / decision | Mitigation |
|---|---|
| Postgres search may not scale or rank as well as a search engine | Keep search behind a `SearchService` interface so OpenSearch can replace it |
| Single database is a shared dependency | Multi-AZ failover, backups; acceptable at this scale |
| Guest sessions and carts add write load and rows to PostgreSQL (every first visit creates a session) | Create the session only when a visitor first needs one (adds to cart or places an order), not on every page view; a nightly job deletes expired sessions (renewal writes at most once an hour per session); index on `expires_at` |
| A guest who clears cookies or switches device loses the cart and the "my orders" list | Accepted (no accounts). Orders stay reachable from any device with the order ID plus phone or email |
| Payment call inside the DB transaction holds inventory locks | Acceptable only for the mock adapter with a 3 s timeout. Redesign to reserve, pay, confirm before any real gateway (D-4) |
| Order flow drifts from the stock count if a status event or cancel races | Optimistic locking on `SUB_ORDER.version`; stock restore happens in the same transaction as the cancel |
| Hindi search quality: PostgreSQL has no Hindi stemming, and users type Hinglish | Substring matching with `pg_trgm` works on Hindi text with no stemmer (implemented, D-15). It does not match spelling variants or Hinglish transliteration ("kurta" vs "कुर्ता"); accept for MVP; OpenSearch if it proves inadequate |
| Guest checkout enables abuse and order enumeration | Session creation (D-18), coupon attempts (D-33) and order placement (D-41) are rate limited per client address; order numbers are random and an order is only readable by its own session (D-36, D-45). Still to do (T37): limits on search and the order lookup, and phone/email verification on lookup (T29) |
| The rate limiter trusts `X-Forwarded-For` from private-range proxies, and counts per server | The backend must never be reachable directly from the internet; with several servers the effective limit is multiplied (accepted at this scale) |
| Browser-to-backend traffic goes through the frontend server | `src/proxy.ts` forwards `/api/*`; the frontend is therefore on the critical path for every API call and must be sized and monitored accordingly |
| Polling for status wastes requests | 30 s interval is acceptable at 100 users; upgrade to SSE if needed |
| Mock payment hides real-gateway complexity (webhooks, pending states) | Adapter models pending/failed/refunded states so a real gateway can replace it. The mock answers at once, so a late authorisation after a timeout (which a real gateway can produce) is not exercised; T44 must handle it |
| Personal data is stored unencrypted (D-42) | Never logged; the managed database's encrypted storage (T35) and the retention job and any column encryption (T37) must exist before release; the owner decides whether column encryption is required |
| Pricing rules may change | The rules are defined in `requirements.md` (FR-2.5 to 2.10) and built in one pure module (T15, T15a; rounding in D-30). A change touches `Pricing`, `CouponRules` and their tests only |
| Coupon codes can be guessed by trying many | `POST /api/v1/cart/coupon` is limited per client address (default 10 a minute, `429 RATE_LIMITED` with `Retry-After`, D-33). The specific reasons (not found, expired, ...) are a deliberate choice of the owner and show that an expired or used-up code exists; the limit and the session limit make bulk guessing slow. Known limit: counts per server, like D-18 |
| Return windows may change | Stored as per-category configuration data and copied onto each order line when the order is placed, so a change never alters existing orders (D-10) |

## 11. Future Evolution

- Extract Inventory and Orders into services only if scale or team size demands it.
- Replace the mock adapter with a real gateway (webhook handling, reconciliation).
- Add notifications (email/SMS), seller portal and native apps; all are currently out of scope.
