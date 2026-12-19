# Verification report

**Result: PASS.** 15 of 15 steps passed.

Run on 2026-12-19 against commit `3d0774f` with 56 uncommitted changes, on Windows_NT 10.0.26300, Node v26.15.0, openjdk version 21.0.13.1 2026-11-17 LTS.
To produce a new one: `cd verify`, `npm install`, then `node run-all.mjs --publish`.

## 1. Steps

| Step | Result | Time |
|---|---|---|
| Backend: build, all unit and integration tests, coverage gate | pass | 164s |
| Backend: known vulnerabilities in Maven dependencies (OSV) | pass | 10s |
| Frontend: lint, including accessibility rules | pass | 5s |
| Frontend: type check | pass | 5s |
| Frontend: all tests, accessibility checks, coverage gate | pass | 50s |
| Frontend: production build | pass | 6s |
| Frontend: end-to-end smoke test of the real build | pass | 4s |
| Frontend: known vulnerabilities in npm packages (high or worse fails) | pass | 2s |
| Documents and code: no damaged text (encoding) | pass | 0s |
| Documents: structure, references, consistency, traceability, facts | pass | 0s |
| Documents: every diagram is valid | pass | 1s |
| Documents: Markdown style | pass | 2s |
| Documents: spelling | pass | 2s |
| Document checks: self-test (damage a copy, confirm it is noticed) | pass | 11s |
| Verification tooling: known vulnerabilities (moderate or worse fails) | pass | 3s |

## 2. Code

**Backend:** 452 tests in 36 test classes, 0 failing, 0 skipped. Unit and integration tests together; the integration tests run on a real PostgreSQL.
Coverage: 97.6% of lines (1,568 of 1,606) and 89.7% of branches (504 of 562). The build fails below 95% lines or 84% branches.

**Frontend:** 495 tests, 0 failing, including automated accessibility checks in English and Hindi.
Coverage: 99.71% of lines, 97.18% of branches, 100% of functions. The build fails below 97% lines or 92% branches.

**End-to-end smoke test** of the real production build: 129 checks passed, 0 failed (redirects, language, 404 pages, escaping of hostile search text, the /api proxy).

**Dependencies:** 130 Maven libraries (82 shipped, 48 used only by tests) were checked against the OSV vulnerability database: none has a known vulnerability. The npm packages were checked with `npm audit`.

The verification tooling itself has 4 low-severity advisories (a math renderer inside the Markdown linter, never used on untrusted input). They are accepted: the suite fails on moderate or worse.

## 3. Documents

| Group of checks | Passed |
|---|---|
| Sanity | 1 of 1 |
| Structure | 8 of 8 |
| References | 6 of 6 |
| Consistency | 9 of 9 |
| Traceability | 3 of 3 |
| Facts | 12 of 12 |

- 226 files were checked for damaged text (Hindi, ₹ and arrows survive intact).
- 9 diagrams were parsed with Mermaid's own grammar; 0 are invalid.
- 10 documents were spell-checked.
- The checks themselves were tested: 44 deliberate mistakes (a wrong return window, a missing task, a broken table, a made-up endpoint, a dependency cycle, garbled text and more) were put into a copy of the documents, and every one was noticed by the right check.

## 4. Requirements: where each one stands

Every requirement in `requirements.md`, the tasks that build it, whether it is built, and the tests that name it.

| Requirement | Tasks | State | Tests that name it |
|---|---|---|---|
| FR-1.1 | T09, T10, T13 | Built | ProductSearchIT.java, RequirementsAcceptanceIT.java |
| FR-1.2 | T09, T10, T13 | Built | ProductSearchIT.java, RequirementsAcceptanceIT.java |
| FR-1.3 | T09, T10, T13 | Built | ProductSearchIT.java, RequirementsAcceptanceIT.java |
| FR-1.4 | T09, T11, T14 | Built | ProductDetailIT.java, RequirementsAcceptanceIT.java, product-detail.test.tsx |
| FR-1.5 | T09, T11, T14 | Built | CatalogueImportValidationIT.java, RequirementsAcceptanceIT.java, catalogue.test.ts, product-detail.test.tsx |
| FR-1.6 | T09, T11, T14 | Built | CartIT.java, ProductDetailIT.java, RequirementsAcceptanceIT.java, cart.test.tsx, product-detail.test.tsx |
| FR-2.1 | T17, T19 | Built | CartIT.java, RequirementsAcceptanceIT.java, product-detail.test.tsx |
| FR-2.2 | T15, T17, T19 | Built | PricingIT.java, PricingTest.java, RequirementsAcceptanceIT.java, cart.test.tsx |
| FR-2.11 | T19 | Built | none yet |
| FR-2.3 | T07, T17, T19 | Built | CartIT.java, GuestSessionIT.java, RequirementsAcceptanceIT.java |
| FR-2.4 | T17, T19 | Built | CartIT.java, RequirementsAcceptanceIT.java, cart.test.tsx |
| FR-2.5 | T15, T19 | Built | CartIT.java, PricingIT.java, PricingTest.java, RequirementsAcceptanceIT.java, cart.test.tsx |
| FR-2.6 | T15a, T19 | Built | CouponRulesTest.java, OrderPlacementIT.java, PricingIT.java, PricingTest.java, RequirementsAcceptanceIT.java |
| FR-2.7 | T15a, T19 | Built | PricingIT.java, RequirementsAcceptanceIT.java |
| FR-2.8 | T15a, T19 | Built | OrderPlacementIT.java, PricingTest.java, RequirementsAcceptanceIT.java |
| FR-2.9 | T15, T19 | Built | OrderPlacementIT.java, PricingIT.java, PricingTest.java, RequirementsAcceptanceIT.java, cart.test.tsx |
| FR-2.10 | T15, T19 | Built | PricingIT.java, PricingTest.java, RequirementsAcceptanceIT.java |
| FR-3.1 | T20, T25 | Built | OrderPlacementIT.java, OrderValidationIT.java, RequirementsAcceptanceIT.java |
| FR-3.2 | T20, T22, T25 | Built | OrderPlacementIT.java, PaymentServiceTest.java |
| FR-3.3 | T20, T21, T23 | Built | InventoryServiceIT.java, OrderPlacementIT.java, OrderSafetyIT.java, RequirementsAcceptanceIT.java |
| FR-3.4 | T20, T23 | Built | OrderPlacementIT.java, RequirementsAcceptanceIT.java |
| FR-3.5 | T20, T22, T23 | Built | OrderPlacementIT.java, PaymentServiceTest.java, RequirementsAcceptanceIT.java |
| FR-3.6 | T04, T20, T23 | Built | ApiConventionsIT.java, OrderSafetyIT.java, RequirementsAcceptanceIT.java |
| FR-3.7 | T20, T23, T25 | Built | OrderPlacementIT.java, RequirementsAcceptanceIT.java, confirmation.test.tsx |
| FR-4.1 | T20, T29, T30 | Partly built | RequirementsAcceptanceIT.java |
| FR-4.2 | T20, T26, T30 | Partly built | OrderPlacementIT.java, RequirementsAcceptanceIT.java, confirmation.test.tsx |
| FR-4.3 | T20, T26 | Partly built | RequirementsAcceptanceIT.java |
| FR-4.4 | T20, T27, T28, T30 | Partly built | RequirementsAcceptanceIT.java |
| FR-5.1 | T31, T34 | Planned | RequirementsAcceptanceIT.java |
| FR-5.2 | T32, T33, T34 | Planned | OrderPlacementIT.java, RequirementsAcceptanceIT.java |
| FR-5.3 | T33, T34 | Planned | RequirementsAcceptanceIT.java, product-detail.test.tsx |
| FR-5.4 | T33, T34 | Planned | none yet |
| FR-5.5 | T33, T34 | Planned | RequirementsAcceptanceIT.java |
| NFR-1 | T10, T12, T40 | Partly built | SeedSearchIT.java |
| NFR-2 | T21, T24, T44 | Partly built | InventoryServiceIT.java, OrderSafetyIT.java, RequirementsAcceptanceIT.java |
| NFR-3 | T03, T05, T35, T42, T43 | Partly built | HealthIT.java, MigrationIT.java, SessionConcurrencyIT.java |
| NFR-4 | T35, T36 | Planned | none yet |
| NFR-5 | T06, T38 | Partly built | components.test.tsx, pages.test.tsx |
| NFR-6 | T06 | Built | none yet |
| NFR-7 | T06, T39 | Partly built | RequirementsAcceptanceIT.java, components.test.tsx, messages.test.ts, money.test.ts, pages.test.tsx, properties.test.ts |
| NFR-8 | T05, T27, T37 | Partly built | ApiDocsDisabledIT.java, OrderValidationIT.java, SearchRobustnessIT.java |
| NFR-8a | T07, T37 | Partly built | GuestSessionIT.java, SessionConcurrencyIT.java, SessionRateLimitIT.java |
| NFR-8b | T37 | Planned | CartIT.java, OrderSafetyIT.java, PricingIT.java, RequirementsAcceptanceIT.java, confirmation.test.tsx |
| NFR-8c | T37 | Planned | OrderSafetyIT.java |
| NFR-8d | T37 | Planned | none yet |
| NFR-9 | T04 | Built | ApiConventionsIT.java, ErrorHandlingIT.java, RequirementsAcceptanceIT.java, SearchRobustnessIT.java |

Summary of 46 requirements: 26 built, 11 partly built, 9 planned.
"Tests that name it" lists tests whose name or comments cite the requirement.

### Built, but no test cites it

FR-2.11, NFR-6.

These are implemented (fully or in part) but no test names them. For some, the behaviour is tested without citing the number; for others, such as responsive layout (NFR-6), no automated test can check it at all, because the test browser has no layout. Treat this list as work to do, not as a pass.

## 5. Backend test classes

| Test class | Tests | Failed | Seconds |
|---|---|---|---|
| order.OrderValidationIT | 58 | 0 | 8.2 |
| cart.CartIT | 35 | 0 | 24.3 |
| session.GuestSessionIT | 32 | 0 | 1.2 |
| catalogue.CatalogueImportValidationIT | 31 | 0 | 1.7 |
| pricing.PricingIT | 30 | 0 | 4.1 |
| catalogue.ProductSearchIT | 29 | 0 | 3.0 |
| order.OrderPlacementIT | 25 | 0 | 7.1 |
| RequirementsAcceptanceIT | 22 | 0 | 30.4 |
| order.OrderSafetyIT | 16 | 0 | 7.7 |
| pricing.PricingTest | 16 | 0 | 0.2 |
| common.DiscountsTest | 15 | 0 | 0.3 |
| session.SessionTokensTest | 13 | 0 | 0.0 |
| catalogue.ProductDetailIT | 12 | 0 | 2.3 |
| common.ApiConventionsIT | 12 | 0 | 0.7 |
| inventory.InventoryServiceIT | 10 | 0 | 1.2 |
| catalogue.CatalogueImporterIT | 9 | 0 | 19.3 |
| payment.MockPaymentGatewayTest | 9 | 0 | 0.2 |
| common.FixedWindowRateLimiterTest | 8 | 0 | 0.0 |
| payment.PaymentServiceTest | 7 | 0 | 0.2 |
| pricing.CouponRulesTest | 7 | 0 | 0.0 |
| catalogue.importer.CatalogueSeedRunnerIT | 6 | 0 | 3.7 |
| catalogue.SeedSearchIT | 5 | 0 | 3.9 |
| common.ErrorHandlingIT | 5 | 0 | 0.1 |
| common.RequestHasherTest | 5 | 0 | 0.0 |
| session.SessionRateLimitIT | 5 | 0 | 1.2 |
| common.MigrationIT | 4 | 0 | 0.0 |
| session.SessionConcurrencyIT | 4 | 0 | 0.3 |
| catalogue.SearchRobustnessIT | 3 | 0 | 19.9 |
| common.ApiDocsDisabledIT | 3 | 0 | 0.9 |
| common.HealthIT | 3 | 0 | 0.0 |
| order.OrderIdsTest | 3 | 0 | 0.1 |
| pricing.CouponRateLimitIT | 3 | 0 | 1.4 |
| session.SessionCleanupIT | 3 | 0 | 0.1 |
| pricing.CouponSeedRunnerIT | 2 | 0 | 0.0 |
| order.OrderRollbackIT | 1 | 0 | 2.7 |
| order.ScratchTest | 1 | 0 | 0.7 |

## 6. What this suite does not prove

- **The CI workflow has never run on GitHub.** Its commands were run locally one by one, and the YAML was only checked for tabs.
- **No pull request can be opened yet:** the repository has no remote, and all commits are on `master`.
- **Colour contrast is not machine-verified.** The unit-test browser cannot compute colours; this needs a real browser (task T38).
- **Rate limiting covers session creation only.** Search and the order lookup are not limited yet (task T37). Counts are in memory per server, so with several servers the real limit is higher.
- **Client address trust:** the limit reads `X-Forwarded-For` from private-range proxies. If the backend were ever reachable directly from the internet, a client could forge it.
- **Maven dependencies** are checked against the OSV vulnerability database by the verification suite (`verify/`) and by a CI job that has not run yet. Dependabot also needs security alerts switched on in the repository settings.
- **Search scale:** keyword matching on descriptions has no index. Measured p95 is 114 ms on 504 products; revisit at a much larger catalogue.
- Still outstanding from earlier: Hindi text review, legal review of the retention periods, an AWS account, pricing and coupons (since built, T15 and T15a), and the checkout and order tasks.
- Order tracking, cancellation and returns are not built, so none of their requirements can be verified yet (see the table above). Checkout and order placement are built, but only personal-data logging is tested for NFR-8c: encryption at rest is not built.
- Passing tests show the code does what the tests say; they cannot show that the requirements themselves are right or complete.
