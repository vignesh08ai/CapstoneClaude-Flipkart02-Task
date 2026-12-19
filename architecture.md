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
| Frontend | React + TypeScript (Next.js or Vite SPA), responsive CSS, `react-i18next` | Responsive web/mobile web (NFR-6), English/Hindi (NFR-7), strong accessibility tooling for WCAG 2.1 AA (NFR-5) |
| Backend | Java 21 + Spring Boot (alternative: Node.js/NestJS) | Mature transaction management, validation, security |
| API style | REST over HTTPS, JSON, OpenAPI spec | Simple, well tooled |
| Database | PostgreSQL | ACID transactions, row-level locking, full-text search, JSONB for specs |
| Search | PostgreSQL full-text search (+ `pg_trgm`) | Enough for 100 users and p95 < 1 s. Move to OpenSearch only if catalogue/traffic grows |
| Cache | Redis (optional at this scale) | Guest cart sessions, catalogue read cache, rate limiting |
| Object storage / CDN | S3-compatible bucket + CDN | Product images, fast page loads (NFR-1) |
| Background jobs | In-process scheduler (e.g. Spring `@Scheduled` / Quartz) | Simulated status progression, stale reservation cleanup |
| Hosting | Containers (Docker) on a managed platform (e.g. AWS ECS/Fargate or Kubernetes), managed PostgreSQL with Multi-AZ | 99.9% availability, backups (NFR-3, NFR-4) |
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
    REDIS[(Redis<br/>sessions, cache)]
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
    CART & CAT & ID --> REDIS
    CDN --- OBJ
```

## 4. Key Components and Responsibilities

| Component | Responsibilities | Requirements |
|---|---|---|
| **Web frontend** | Search/filter UI, product page with variant selector, cart, checkout, order timeline, return/cancel screens; language switch (EN/HI), INR formatting, accessible and responsive layout; polls order status every <= 30 s | FR-1.x to FR-5.x, NFR-5, 6, 7 |
| **CDN / object storage** | Serves product images and static bundles | NFR-1 |
| **Load balancer / gateway** | TLS termination (HTTPS only), routing, health checks, basic rate limiting | NFR-3, NFR-8 |
| **API layer** | Request validation, authentication/guest-session resolution, error mapping, idempotency-key handling, OpenAPI contract | FR-3.6, NFR-8, NFR-9 |
| **Identity & guest session** | Optional registration/login; issues signed guest session token; merges guest cart into user cart on login; guest order lookup (order ID + phone/email) with rate limiting | FR-2.3, FR-4.1, NFR-8 |
| **Catalogue & search** | Products, variants, categories, brands, sellers, ratings; keyword search and combined filters (category, price, brand, rating); sorting and pagination | FR-1.1 to FR-1.6 |
| **Cart** | Add/update/remove lines; limit quantity to stock; compute subtotal, discounts, delivery estimate through a pricing service; persist per user or guest | FR-2.x |
| **Pricing (inside Cart/Checkout)** | Discount and delivery-charge calculation behind an interface, so rules (still undefined) can be plugged in | FR-2.2 |
| **Inventory** | Stock per variant; atomic decrement at order placement; restore on cancel/return; prevents overselling | FR-3.3, FR-3.4, FR-5.1, NFR-2 |
| **Checkout & Order** | Address capture and PIN validation; creates order and lines in one transaction together with inventory deduction; idempotent placement; confirmation | FR-3.x |
| **Payment adapter (mock)** | Same interface a real gateway would use (`authorize`, `capture`, `refund`); simulates UPI/card success, failure, pending; COD handled as pay-on-delivery | FR-3.2, FR-3.5, FR-5.4 |
| **Order tracking** | Order state machine (Placed → Packed → Shipped → Out for Delivery → Delivered, plus Cancelled/Returned); stores timestamped history; rejects invalid transitions; internal endpoint to push status events | FR-4.x |
| **Cancellation & returns** | Cancel when status is Placed/Packed; return request within category-specific window; refund via payment adapter; return window config per category | FR-5.x |
| **Scheduler / simulator** | Advances simulated orders through statuses; expires pending payments | FR-4.4 |
| **PostgreSQL** | System of record for all domain data; transactions, constraints, backups | NFR-2, NFR-4 |
| **Redis** | Guest session and cart cache, hot catalogue queries, rate-limit counters. System remains correct if Redis is lost (DB is source of truth) | NFR-1 |

## 5. Data Model (core entities)

```mermaid
erDiagram
    CATEGORY ||--o{ PRODUCT : contains
    CATEGORY { int id string name int return_window_days }
    BRAND ||--o{ PRODUCT : makes
    SELLER ||--o{ PRODUCT : sells
    PRODUCT ||--o{ VARIANT : has
    PRODUCT { int id string title text description jsonb specs numeric avg_rating }
    VARIANT ||--|| INVENTORY : tracks
    VARIANT { int id string size string colour numeric price string sku }
    INVENTORY { int variant_id int available int version }
    USER ||--o{ ORDER : places
    CART ||--o{ CART_LINE : has
    CART_LINE }o--|| VARIANT : refers
    ORDER ||--o{ ORDER_LINE : contains
    ORDER_LINE }o--|| VARIANT : refers
    ORDER ||--o{ ORDER_STATUS_EVENT : history
    ORDER ||--|| PAYMENT : paid_by
    ORDER ||--o{ RETURN_REQUEST : may_have
    ORDER { uuid id string status string guest_contact jsonb address string idempotency_key timestamp delivered_at }
    PAYMENT { uuid id string method string state numeric amount }
    RETURN_REQUEST { uuid id string reason string state numeric refund_amount }
```

Notes:
- `CATEGORY.return_window_days` is the per-category configurable return window (FR-5.2).
- `ORDER.idempotency_key` has a unique constraint (FR-3.6).
- `ORDER.address` is a snapshot, so later address edits do not change past orders.
- Prices and discounts are copied onto order lines at placement.

## 6. Key Data Flows

### 6.1 Search and browse
```mermaid
sequenceDiagram
    participant U as Browser
    participant A as API
    participant R as Redis
    participant D as PostgreSQL
    U->>A: GET /products?q=shoes&brand=X&price=500-2000&rating=4
    A->>R: lookup cached result
    alt cache miss
        A->>D: full-text query + filters
        D-->>A: rows
        A->>R: store (short TTL)
    end
    A-->>U: results, facets, pagination
```

### 6.2 Checkout with atomic inventory deduction
```mermaid
sequenceDiagram
    participant U as Browser
    participant A as API
    participant O as Order module
    participant I as Inventory
    participant P as Payment (mock)
    participant D as PostgreSQL
    U->>A: POST /orders (cart, address, method, Idempotency-Key)
    A->>O: placeOrder
    O->>D: BEGIN
    O->>D: check idempotency key (return existing order if found)
    O->>I: deduct stock per line
    I->>D: UPDATE inventory SET available = available - n<br/>WHERE variant_id=? AND available >= n
    alt any row not updated
        O->>D: ROLLBACK
        O-->>U: 409 insufficient stock, cart adjusted
    else all deducted
        O->>P: authorize (UPI/Card) or mark COD pending
        alt payment fails
            O->>D: ROLLBACK (stock restored)
            O-->>U: 402 payment failed, retry
        else success
            O->>D: insert order, lines, payment, status=Placed
            O->>D: COMMIT
            O-->>U: 201 order id + confirmation
        end
    end
```
The conditional `UPDATE ... WHERE available >= n` makes the deduction atomic without explicit locks, so two concurrent buyers cannot both take the last unit. Lines are processed in a fixed order (by variant id) to avoid deadlocks.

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
    U->>R: cancel order / request return
    R->>D: load order + category window
    alt cancel and status in (Placed, Packed)
        R->>I: restore stock
        R->>P: refund (if prepaid)
        R->>D: status = Cancelled
    else return and now <= delivered_at + window
        R->>D: create return request, status = Return Requested
        R->>P: refund on approval/receipt
    else not eligible
        R-->>U: 422 with reason and window
    end
```

## 7. Order State Machine

```mermaid
stateDiagram-v2
    [*] --> Placed
    Placed --> Packed
    Placed --> Cancelled
    Packed --> Shipped
    Packed --> Cancelled
    Shipped --> OutForDelivery
    OutForDelivery --> Delivered
    Delivered --> ReturnRequested
    ReturnRequested --> Returned
    Returned --> [*]
    Delivered --> [*]
    Cancelled --> [*]
```

## 8. Non-Functional Approach

| NFR | How the architecture addresses it |
|---|---|
| NFR-1 Performance | Indexed Postgres queries and full-text index, Redis cache for hot queries, CDN for images, pagination; load test at 100 users with headroom (e.g. 3x) |
| NFR-2 Integrity | Single-database ACID transactions, conditional stock update, unique idempotency key, `CHECK (available >= 0)` constraint as a last line of defence |
| NFR-3 Availability | At least 2 stateless app instances across zones behind a load balancer, health checks, rolling deploys, Multi-AZ managed PostgreSQL with automatic failover |
| NFR-4 Durability | Automated daily backups plus point-in-time recovery, tested restores, no business data only in Redis |
| NFR-5 Accessibility | Semantic HTML, keyboard navigation, ARIA for the status timeline and filters, colour contrast checks, automated axe tests in CI plus manual audit |
| NFR-6 Responsive | Mobile-first CSS, breakpoints for phone/tablet/desktop |
| NFR-7 Localisation | i18n resource bundles (en, hi), `Intl.NumberFormat('en-IN')` for ₹, PIN code validation (6 digits), UTF-8 end to end |
| NFR-8 Security (baseline) | HTTPS only, parameterised queries, input validation, signed httpOnly session cookies, CSRF protection, rate limiting on search and guest order lookup, no card data stored (mock payments) |
| NFR-9 Usability | Consistent error format (`code`, `message`, `field`), loading and empty states |

## 9. Deployment View

```mermaid
flowchart LR
    Dev[CI/CD pipeline] --> Reg[Container registry]
    Reg --> App1[App instance 1<br/>zone A]
    Reg --> App2[App instance 2<br/>zone B]
    LB2[Load balancer] --> App1 & App2
    App1 & App2 --> PG[(PostgreSQL primary<br/>zone A)]
    PG -. replication .-> PGS[(Standby<br/>zone B)]
    App1 & App2 --> RD[(Redis)]
```
Environments: local (Docker Compose), test, production.

## 10. Risks and Trade-offs

| Risk / decision | Mitigation |
|---|---|
| Postgres search may not scale or rank as well as a search engine | Keep search behind a `SearchService` interface so OpenSearch can replace it |
| Single database is a shared dependency | Multi-AZ failover, backups; acceptable at this scale |
| Guest checkout enables abuse and order enumeration | Rate limiting, unguessable order IDs (UUID) plus phone/email verification on lookup |
| Polling for status wastes requests | 30 s interval is acceptable at 100 users; upgrade to SSE if needed |
| Mock payment hides real-gateway complexity (webhooks, pending states) | Adapter models pending/failed/refunded states so a real gateway can replace it |
| Discount and delivery rules undefined | Isolated pricing interface; rules to be supplied by the business |
| Return windows undefined | Stored as per-category configuration data, not code |

## 11. Future Evolution
- Extract Inventory and Orders into services only if scale or team size demands it.
- Replace the mock adapter with a real gateway (webhook handling, reconciliation).
- Add notifications (email/SMS), seller portal and native apps; all are currently out of scope.
