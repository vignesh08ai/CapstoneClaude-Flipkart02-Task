# Storefront

Customer-facing e-commerce platform: catalogue and search, cart and checkout, order tracking, cancellations and returns.

## Documents

| File | Purpose |
|---|---|
| `requirements.md` | Functional and non-functional requirements |
| `architecture.md` | High-level design: components, data model, flows |
| `design-review.md` | Review findings and agreed decisions (D-1 to D-14) |
| `impl-plan.md` | Dependency-ordered task list (T01 to T44) |

## Layout

| Path | Contents |
|---|---|
| `backend/` | Spring Boot 4 / Java 21 modular monolith (Maven) |
| `docker-compose.yml` | Local PostgreSQL (Redis is optional and not used yet; tests need neither) |
| `.github/workflows/ci.yml` | CI: build and test the backend |

| `frontend/` | Next.js 16 / React 19 / TypeScript web app, English and Hindi (npm) |

## Backend

Requires Java 21. No Maven or Docker needed to build and test; the wrapper downloads Maven.

```
cd backend
./mvnw verify          # Windows: mvnw.cmd verify
```

Integration tests (`*IT`) start a real PostgreSQL inside the test JVM, so they run without Docker.

To try the application without Docker or any database install, run it on a throwaway embedded PostgreSQL
(data is lost when it stops):

```
STOREFRONT_SEED_ENABLED=true ./mvnw spring-boot:test-run     # Windows PowerShell: $env:STOREFRONT_SEED_ENABLED="true"; ./mvnw.cmd spring-boot:test-run
```

Then start the frontend (`npm run dev` in `frontend/`) and open http://localhost:3000. Over plain HTTP some browsers
refuse `Secure` cookies; if the session does not stick, also set `STOREFRONT_SESSION_SECURE_COOKIE=false` for the backend.

With a real PostgreSQL (for example `docker compose up -d`): `./mvnw spring-boot:run`.
Settings come from `DB_URL`, `DB_USER`, `DB_PASSWORD` (defaults match `docker-compose.yml`).

Useful URLs when running: `/actuator/health`, `/v3/api-docs`, `/swagger-ui.html`.

## Frontend (task T06)

Requires Node 22 or newer.

```
cd frontend
npm ci
npm run dev        # http://localhost:3000 (redirects to /en)
npm run lint       # includes accessibility rules
npm run typecheck
npm test           # unit tests plus automated accessibility (axe) checks in English and Hindi
npm run build
```

- Every URL starts with a language: `/en/...` or `/hi/...`. Text lives in `frontend/messages/en.json` and `hi.json`;
  a test fails if the two files differ in keys or if a Hindi entry is still English.
- Use `Link`, `usePathname` and `useRouter` from `@/i18n/navigation`, not from `next/*`, so links keep the language.
- Money: `formatPaise(129900)` gives `₹1,299`, with Indian digit grouping (`src/lib/money.ts`).
- API calls: `apiGet` in `src/lib/api.ts`. The browser calls `/api/*` on its own origin and Next forwards it to the
  backend (`BACKEND_URL`, default `http://localhost:8080`), so there is no CORS and later session cookies work.
- The Hindi interface text is a first draft by the implementer and needs review by a Hindi speaker (D-14).

## Catalogue API (tasks T09 to T11)

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/products` | Search and filter. Parameters: `q`, `category` (repeatable slug), `brand` (repeatable id), `minPricePaise`, `maxPricePaise`, `minRating`, `inStock`, `sort` (`relevance`, `price_asc`, `price_desc`, `rating`, `newest`), `lang` (`en`, `hi`), `page` (from 0), `size` (1 to 50). Returns items, paging and facet counts |
| `GET /api/v1/products/{id}?lang=hi` | Product page: images, specs, seller, variants with price, discount and stock state |

Prices are integer paise. Exact stock is never returned; variants carry `inStock` and `lowStock`.

### Seed data

About 500 fictional products (504 products, 2,490 variants, 504 Hindi translations) are in `backend/src/main/resources/seed/`.
Load them into a local database with `STOREFRONT_SEED_ENABLED=true` (skipped if products already exist).
To regenerate the files, run `java tools/GenerateSeed.java` from `backend/`; the output is deterministic.
Hindi text is machine-generated and needs review by a Hindi speaker (decision D-14).

To load a real catalogue, write `products.tsv`, `variants.tsv` and optionally `translations.tsv` in the same
tab-separated format (see the header of `CatalogueImporter`) into a folder and set
`STOREFRONT_SEED_LOCATION=file:/path/to/folder/`. Re-importing updates products and prices and never resets stock.

## Guest session (task T07)

There are no accounts (decision D-17). A visitor gets a session when they first need one.

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/session` | Is there a session? Returns the CSRF token if so. Never creates one |
| `POST /api/v1/session` | Start a session (sets the cookie), or return the existing one |
| `DELETE /api/v1/session` | End the session and forget this browser. Needs `X-CSRF-Token` |

- The cookie (`__Host-sid`) is HttpOnly, Secure and SameSite=Lax. The server stores only a hash of its value.
- A controller method that takes a `GuestSession` parameter is protected: no valid cookie gives 401 `SESSION_REQUIRED`;
  any method other than GET, HEAD or OPTIONS also needs the `X-CSRF-Token` header, otherwise 403 `CSRF_INVALID`.
- In the frontend use `sendWithSession(...)` from `src/lib/session.ts`. It starts the session on demand, sends the CSRF
  token, and retries once if the session has expired.

## Conventions (task T04)

- Every error is an `ApiError`: `code`, `message`, `correlationId`, optional `fieldErrors`.
- Every response carries `X-Correlation-Id`; send your own (8 to 64 characters: letters, digits, `-`, `_`) to trace a request.
- Endpoints that must be safe to retry take an `IdempotencyKey` parameter, read from the `Idempotency-Key` header.
- Schema changes go through Flyway; see `backend/docs/migrations.md`.
