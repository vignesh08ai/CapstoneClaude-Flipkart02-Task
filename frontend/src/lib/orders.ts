import { ApiError, apiGet } from "./api";
import { clearCartCount } from "./cart";
import { resetSessionCache, sendWithSession } from "./session";
import type { AppLocale } from "@/i18n/routing";

/**
 * Checkout client (T25; FR-3.1 to FR-3.7). Mirrors OrderRequest and OrderResponse in the backend; all money is
 * integer paise and is only shown, never calculated, here.
 *
 * Browser only: it goes through session.ts. An order belongs to the guest session that placed it, so it is read
 * in the browser with the visitor's own cookie, never on the server (decision D-45).
 */

export type PaymentMethod = "UPI" | "CARD" | "COD";
export const PAYMENT_METHODS: readonly PaymentMethod[] = ["UPI", "CARD", "COD"];

/**
 * The outcomes of the simulated payment (decision D-38). There is no real card or UPI entry anywhere: the
 * outcome of a card or UPI payment is chosen with one of these tokens, so every case can be tried on purpose.
 */
export const TEST_OUTCOMES = ["tok_success", "tok_declined", "tok_insufficient_funds", "tok_timeout"] as const;
export type TestOutcome = (typeof TEST_OUTCOMES)[number];

export interface OrderContact {
  name: string;
  phone: string;
  email: string;
}

export interface OrderAddress {
  line1: string;
  line2?: string;
  landmark?: string;
  city: string;
  state: string;
  pin: string;
}

export interface OrderRequestBody {
  expectedTotalPaise: number;
  contact: OrderContact;
  address: OrderAddress;
  payment: { method: PaymentMethod; token?: string };
}

export interface OrderLine {
  variantId: number;
  productId: number;
  title: string;
  sku: string;
  size?: string;
  colour?: string;
  imageUrl?: string;
  quantity: number;
  unitPricePaise: number;
  mrpPaise: number;
  linePricePaise: number;
  couponSharePaise: number;
  /** Days after delivery within which it can be returned; 0 means not returnable. */
  returnWindowDays: number;
}

export interface OrderShipment {
  sellerId: number;
  sellerName: string;
  status: string;
  itemsValuePaise: number;
  couponSharePaise: number;
  deliveryChargePaise: number;
  totalPaise: number;
  lines: OrderLine[];
  events: { status: string; at: string }[];
}

export interface Order {
  orderId: string;
  placedAt: string;
  status: string;
  contact: OrderContact;
  address: OrderAddress;
  payment: { method: PaymentMethod; state: string };
  coupon?: { code: string; discountPaise: number };
  shipments: OrderShipment[];
  totals: {
    mrpTotalPaise: number;
    itemsValuePaise: number;
    productDiscountPaise: number;
    couponDiscountPaise: number;
    deliveryPaise: number;
    totalPaise: number;
  };
}

/** One random key for one attempt to place an order (the server needs 16 to 64 letters, digits, '-' or '_'). */
export function newIdempotencyKey(): string {
  const bytes = new Uint8Array(16);
  // getRandomValues also works on a page that is not served over https (a phone on the local network), randomUUID does not.
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

/**
 * Places the order from the guest's cart. Send the same `idempotencyKey` again when retrying the same attempt,
 * so a double click or a lost answer can never create two orders (FR-3.6).
 */
export async function placeOrder(body: OrderRequestBody, idempotencyKey: string, locale: AppLocale): Promise<Order> {
  const order = await sendWithSession<Order>("POST", `/api/v1/orders?lang=${locale}`, body, { idempotencyKey });
  clearCartCount();
  return order;
}

/** One order of this browser's session, or undefined when it is not found or there is no session (nothing is created by looking). */
export async function getOrder(orderId: string, options: { signal?: AbortSignal } = {}): Promise<Order | undefined> {
  try {
    return await apiGet<Order>(`/api/v1/orders/${encodeURIComponent(orderId)}`, undefined, { ...options, cache: "no-store" });
  } catch (error) {
    if (error instanceof ApiError && (error.code === "ORDER_NOT_FOUND" || error.code === "SESSION_REQUIRED")) {
      if (error.code === "SESSION_REQUIRED") resetSessionCache();
      return undefined;
    }
    throw error;
  }
}

// ---- checking the form (the server checks everything again, NFR-8) ----

export type FieldName =
  | "name"
  | "phone"
  | "email"
  | "line1"
  | "line2"
  | "landmark"
  | "city"
  | "state"
  | "pin";

/** Why a field is wrong; the screen has its own wording for each in both languages. */
export type FieldProblem = "required" | "tooShort" | "tooLong" | "badCharacters" | "phone" | "email" | "pin";

const CONTROL = /[\u0000-\u001f\u007f-\u009f]/;

/** A phone number as typed: spaces, dashes and a +91 or 0 prefix are removed, leaving the ten digits the server wants. */
export function normalisePhone(raw: string): string {
  const digits = raw.replace(/[\s\-()]/g, "");
  if (/^\+91\d{10}$/.test(digits)) return digits.slice(3);
  if (/^91\d{10}$/.test(digits)) return digits.slice(2);
  if (/^0\d{10}$/.test(digits)) return digits.slice(1);
  return digits;
}

function textProblem(value: string, min: number, max: number, required: boolean): FieldProblem | undefined {
  const v = value.trim();
  if (v === "") return required ? "required" : undefined;
  if (CONTROL.test(value)) return "badCharacters";
  if (v.length < min) return "tooShort";
  if (v.length > max) return "tooLong";
  return undefined;
}

/** The problem with each field, or none. The same limits as the server's OrderRequest. */
export function checkField(field: FieldName, value: string): FieldProblem | undefined {
  switch (field) {
    case "name":
      return textProblem(value, 2, 80, true);
    case "line1":
      return textProblem(value, 3, 120, true);
    case "line2":
      return textProblem(value, 0, 120, false);
    case "landmark":
      return textProblem(value, 0, 80, false);
    case "city":
    case "state":
      return textProblem(value, 2, 60, true);
    case "phone":
      return value.trim() === "" ? "required" : /^[6-9]\d{9}$/.test(normalisePhone(value)) ? undefined : "phone";
    case "email":
      return value.trim() === ""
        ? "required"
        : value.trim().length <= 254 && /^[A-Za-z0-9._%+'-]{1,64}@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/.test(value.trim())
          ? undefined
          : "email";
    case "pin":
      return value.trim() === "" ? "required" : /^[1-9]\d{5}$/.test(value.trim()) ? undefined : "pin";
  }
}

/** The server's field path (for example `address.pin`) as one of the form's fields. */
export function fieldFromPath(path: string): FieldName | undefined {
  const map: Record<string, FieldName> = {
    "contact.name": "name",
    "contact.phone": "phone",
    "contact.email": "email",
    "address.line1": "line1",
    "address.line2": "line2",
    "address.landmark": "landmark",
    "address.city": "city",
    "address.state": "state",
    "address.pin": "pin",
  };
  return map[path];
}

// ---- understanding a refusal ----

export interface StockLine {
  variantId: number;
  title: string;
  requested: number;
  available: number;
  action: "REDUCED" | "REMOVED";
}

export type CheckoutFailure =
  | { kind: "priceChanged"; currentTotalPaise?: number }
  | { kind: "stock"; lines: StockLine[] }
  | { kind: "coupon"; code: string }
  | { kind: "payment"; code: "PAYMENT_DECLINED" | "PAYMENT_INSUFFICIENT_FUNDS" | "PAYMENT_TIMEOUT" }
  | { kind: "validation"; fields: Partial<Record<FieldName, string>> }
  | { kind: "cartEmpty" }
  | { kind: "rateLimited" }
  | { kind: "session" }
  | { kind: "network" }
  | { kind: "other" };

function isStockLine(x: unknown): x is StockLine {
  const l = x as StockLine;
  return typeof l === "object" && l !== null && typeof l.title === "string" && typeof l.requested === "number" && typeof l.available === "number";
}

/** Turns whatever went wrong into one of the cases the checkout screen has wording for. */
export function classifyFailure(error: unknown): CheckoutFailure {
  if (error instanceof ApiError) {
    const { code, details } = error;
    if (code === "PRICE_CHANGED") {
      const total = (details as { currentTotalPaise?: unknown } | undefined)?.currentTotalPaise;
      return { kind: "priceChanged", currentTotalPaise: typeof total === "number" ? total : undefined };
    }
    if (code === "INSUFFICIENT_STOCK") {
      const lines = (details as { lines?: unknown } | undefined)?.lines;
      return { kind: "stock", lines: Array.isArray(lines) ? lines.filter(isStockLine) : [] };
    }
    if (code.startsWith("COUPON_")) return { kind: "coupon", code };
    if (code === "PAYMENT_DECLINED" || code === "PAYMENT_INSUFFICIENT_FUNDS" || code === "PAYMENT_TIMEOUT") {
      return { kind: "payment", code };
    }
    if (code === "VALIDATION_FAILED") {
      const fields: Partial<Record<FieldName, string>> = {};
      for (const e of error.fieldErrors) {
        const field = fieldFromPath(e.field);
        if (field) fields[field] = e.message;
      }
      return { kind: "validation", fields };
    }
    if (code === "CART_EMPTY") return { kind: "cartEmpty" };
    if (code === "RATE_LIMITED") return { kind: "rateLimited" };
    if (code === "SESSION_REQUIRED") return { kind: "session" };
    return { kind: "other" };
  }
  return error instanceof Error && error.name === "NetworkError" ? { kind: "network" } : { kind: "other" };
}
