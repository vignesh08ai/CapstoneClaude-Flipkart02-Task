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
| `docker-compose.yml` | Local PostgreSQL and Redis (optional for tests) |
| `.github/workflows/ci.yml` | CI: build and test the backend |

The Next.js frontend (T06) has not been started.

## Backend

Requires Java 21. No Maven or Docker needed to build and test; the wrapper downloads Maven.

```
cd backend
./mvnw verify          # Windows: mvnw.cmd verify
```

Integration tests (`*IT`) start a real PostgreSQL inside the test JVM, so they run without Docker.

To run the application you need PostgreSQL. With Docker: `docker compose up -d`, then `./mvnw spring-boot:run`.
Settings come from `DB_URL`, `DB_USER`, `DB_PASSWORD` (defaults match `docker-compose.yml`).

Useful URLs when running: `/actuator/health`, `/v3/api-docs`, `/swagger-ui.html`.

## Conventions (task T04)

- Every error is an `ApiError`: `code`, `message`, `correlationId`, optional `fieldErrors`.
- Every response carries `X-Correlation-Id`; send your own (8 to 64 characters: letters, digits, `-`, `_`) to trace a request.
- Endpoints that must be safe to retry take an `IdempotencyKey` parameter, read from the `Idempotency-Key` header.
- Schema changes go through Flyway; see `backend/docs/migrations.md`.
