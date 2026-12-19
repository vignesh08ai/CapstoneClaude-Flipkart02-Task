# Flipkart-style E-commerce – Requirements

Source: `FlipkartRequirement.docx` (User Story), refined through Q&A.

## 1. Scope and Decisions

| Topic | Decision |
|---|---|
| Users | Customers only (seller/admin tools out of scope) |
| Platforms | Responsive web, including mobile web (no native apps) |
| Authentication | **Guests only: no registration or login (D-17).** A guest session, kept in a browser cookie, identifies the visitor |
| Payments | Mock/simulated gateway for UPI, Card and COD (no real money movement) |
| Returns | Eligible return window is configurable per product category |
| Order status updates | Produced via internal API / simulated events; UI polls or refreshes |
| Notifications | Email/SMS out of scope |
| Scale | 100 concurrent users (confirmed) |
| Locale | INR currency, Indian addresses, English + Hindi |

## 2. Functional Requirements

### 2.1 Product Catalogue, Search & Filtering

- **FR-1.1** Users can search products by keyword. Results are shown 20 to a page with previous and next links. Each product shows its picture, name, brand, price, the M.R.P. and percentage off when discounted, its rating, and an "Out of stock" mark when sold out.
- **FR-1.2** Results can be filtered by category, price range (₹), brand and customer rating, and sorted (relevance, price, rating, newest); filters can be combined and cleared. The choices are kept in the page address, so a filtered page can be shared and works without JavaScript.
- **FR-1.3** Results show an empty-state message when nothing matches, and a plain-language message with a retry link when the shop's server cannot be reached.
- **FR-1.4** The product detail page shows images, price, stock availability, variant selectors (size/colour), key specifications and seller info.
- **FR-1.5** Selecting a variant updates price, images and stock availability for that variant. A variant with pictures of its own shows only those; a variant without any shows the pictures shared by all variants.
- **FR-1.6** Out-of-stock variants are clearly marked and cannot be added to cart.

### 2.2 Cart

- **FR-2.1** Guests can add items, change quantities and remove items.
- **FR-2.2** The cart shows real-time subtotal, discounts and estimated delivery charges, recalculated on every change.
- **FR-2.11** The Cart link in the page header shows how many items are in the cart (the sum of the quantities) once there are any, in English and Hindi, and its accessible name includes the number (for example "Cart, 3 items"). It changes when the guest adds, changes or removes an item, without reloading the page. A visitor with no session sees no number and no session is created by looking. If the cart cannot be read the number is simply left out.
- **FR-2.3** The cart is stored on the server against the guest session, so it survives page reloads and browser restarts. It is removed after 30 days without a visit. Clearing cookies or switching device starts an empty cart.
- **FR-2.4** Quantity is limited to available stock; the user is told when the limit is reached.
- **FR-2.5 Product discount.** Each variant has a list price (MRP) and a selling price. The difference is shown as "% off" and is always applied.
- **FR-2.6 Coupons.** The user can enter one coupon code in the cart or at checkout. A coupon is either a percentage or a flat amount, and has an optional maximum discount, a minimum order value, a validity period and a usage limit. Invalid, expired or ineligible codes show a clear reason. The user can remove a coupon. A coupon that stops being valid after the cart changes (for example it expires, or the cart falls below the minimum order value) is shown as not applied, with the reason, and is not charged.
- **FR-2.7 Discount combination.** The product discount always applies. At most one coupon applies on top. Totals never go below zero.
- **FR-2.8 Coupon on split orders.** The coupon discount is shared across items in proportion to their value, so each seller shipment has a correct total (needed for refunds and delivery-charge checks).
- **FR-2.9 Delivery charge.** A flat ₹40 per seller shipment, free when that shipment's value (after discounts) is ₹500 or more. The cart shows the charge per shipment and the total.
- **FR-2.10 COD.** Cash on Delivery has no extra fee and no order-value limit.

### 2.3 Checkout

- **FR-3.1** Guests enter name, phone, email and delivery address, with PIN code validation (six digits, the first not 0). There is no saved address book.
- **FR-3.2** Users can pick a payment option: UPI, Card or Cash on Delivery (all mocked).
- **FR-3.3** Placing an order deducts inventory **atomically**; concurrent orders must never oversell stock.
- **FR-3.4** If stock is insufficient at placement, the order is rejected with a clear message and the cart is adjusted: each short line is lowered to the stock that is left, or removed when none is left.
- **FR-3.5** Mock payment failure leaves the order unplaced and inventory unchanged; the user can retry or choose another method.
- **FR-3.6** Order placement is idempotent (double-click / retry does not create duplicate orders).
- **FR-3.7** An order confirmation with an order ID is shown on success.

### 2.4 Order Tracking & Lifecycle

- **FR-4.1** The orders placed from the current browser are listed under "My orders" (this is the order history; it is tied to the guest session). From any device, a guest can also look up one order using its order ID plus the phone number or email used at checkout. **Assumption:** "My orders" shows only orders from this browser session; confirm this is acceptable for the user story's "order history".
- **FR-4.2** At checkout the cart is split into one shipment (sub-order) per seller. Each shipment shows its own status timeline: Placed → Packed → Shipped → Out for Delivery → Delivered, with timestamps. The order shows an overall status derived from its shipments (e.g. "Partially delivered").
- **FR-4.3** Shipment status changes only move forward through the allowed transitions (plus Cancelled and Delivery Failed branches); invalid transitions are rejected. A cancel and a status update arriving together cannot both succeed.
- **FR-4.4** Status updates are applied through an internal API/simulated events and appear in the UI within 30 seconds (poll/refresh).

### 2.5 Cancellations & Returns

- **FR-5.1** Users can cancel a shipment that has not yet shipped (Placed or Packed); inventory is restored on cancellation.
- **FR-5.2** Users can request a return/refund per item (order line, with quantity) for a delivered shipment within the return window configured for the item's category. The window in force at order placement applies, even if configuration changes later.
- **FR-5.3** Requests outside the window are refused with the reason and window shown. Items with a window of 0 days show "Not returnable" on the product page and in the order.
- **FR-5.4** Refunds (mocked) go to the original payment method; for COD the user provides refund details.
- **FR-5.5** Return/cancel status is visible in the order timeline. A return request moves through Requested → Approved/Rejected → Received → Refunded, separately from the shipment status.

## 3. Non-Functional Requirements

| ID | Area | Requirement |
|---|---|---|
| NFR-1 | Performance | Supports 100 concurrent users; search results p95 < 1 s; page load < 3 s on a typical broadband connection |
| NFR-2 | Concurrency/Integrity | Inventory deduction is atomic and consistent (transaction/locking); no overselling under concurrent checkout |
| NFR-3 | Availability | 99.9% monthly availability |
| NFR-4 | Durability | Orders, payments and inventory data are durable; regular backups and recovery supported |
| NFR-5 | Accessibility | WCAG 2.1 AA compliance |
| NFR-6 | Responsiveness | Usable on mobile, tablet and desktop browsers |
| NFR-7 | Localisation | Prices in INR (₹, Indian number format); Indian address format with PIN validation; UI in English and Hindi |
| NFR-8 | Security: transport and input | HTTPS only with HSTS; security headers (CSP, X-Content-Type-Options, frame protection); server-side validation of all input; protection against the OWASP Top 10 (injection, XSS, CSRF); API documentation not published in production |
| NFR-8a | Security: guest session | Session token is random with at least 256 bits and stored only as a hash on the server; cookie is httpOnly, Secure and SameSite=Lax; the session expires after 30 days without a visit, and the cookie is re-sent whenever a visit renews the session so the browser and the server agree on the expiry; starting sessions is rate limited per client address; CSRF protection on every state-changing request; the session is created only when first needed |
| NFR-8b | Security: access control | Users can only read and change their own carts, orders and returns; guest order lookup needs order ID plus phone/email, returns a generic "not found", and is rate limited; internal status endpoint needs a service credential and is not reachable from the internet |
| NFR-8c | Security: data protection | Personal data (name, phone, email, address) encrypted at rest and never written to logs; no real card data stored; defined retention period with automated deletion; secrets kept in a secrets manager, not in code |
| NFR-8d | Security: assurance | Dependency vulnerability scanning in CI; audit log of order, cancel, return and refund actions; security tests (OWASP ZAP or equivalent) before release |
| NFR-9 | Usability | Clear error messages and loading states for all flows |

## 4. Out of Scope

- Seller/admin back office and catalogue management
- Native mobile apps
- Real payment gateway and real logistics integration
- Registration, login, password reset, saved addresses and saved carts across devices (guest sessions only)
- Email/SMS/push notifications
- Automatic cart-level offers, payment-method offers, COD fees or limits, and delivery rates by PIN code or weight

## 5. Assumptions and Open Items

- Scale is **confirmed** as 100 concurrent users.
- Security requirements were **expanded on the owner's request** (NFR-8 to NFR-8d). The retention period is set below.
- **Return windows (decided, adopted recommended defaults).** Days counted from delivery. 0 means the item cannot be returned, only cancelled before shipping.

  | Category | Return window |
  |---|---|
  | Fashion | 15 days |
  | Electronics | 10 days |
  | Mobiles | 7 days |
  | Home & Furniture | 10 days |
  | Books | 7 days |
  | Beauty & Personal Care | 7 days |
  | Grocery & Perishables | 0 (not returnable) |

  These live in configuration data, so the business can change them without code changes (FR-5.2).
- **Personal-data retention (decided, adopted recommended default).** Order and payment records are kept 7 years for tax and accounting. Name, phone, email and address on an order are anonymised 3 years after the order completes. Guest carts expire after 30 days. There are no accounts. A guest who asks for deletion of their order data has name, phone, email and address anonymised, subject to the legal retention above. **Legal or compliance review should confirm these periods before release.**
- **Catalogue data (decided).** Generated seed data: about 500 products across the 7 categories above, at least 5 sellers, variants with size/colour, ratings and placeholder images. A CSV import path allows real data later.
- **Hindi content (decided).** Interface text is translated by a person. Seed product text is machine-translated and sampled by a Hindi speaker before release; English is the fallback.
- **Hosting (decided).** AWS, Mumbai region (ap-south-1), so data stays in India.
- Discount and delivery-charge rules are now defined (FR-2.5 to FR-2.10). Assumptions I made in the detail that you did not specify: coupon rounding is to the nearest paisa with the remainder given to the largest line; refunds for a cancelled or returned item include its share of the coupon discount; a refunded item does not retroactively add a delivery charge to its shipment. Adopted as the recommended defaults.
