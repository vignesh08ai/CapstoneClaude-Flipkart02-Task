import { ApiError, apiGet } from "./api";
import { getSession, resetSessionCache, sendWithSession } from "./session";
import type { AppLocale } from "@/i18n/routing";

/**
 * Guest cart client (T17, FR-2.1, FR-2.3, FR-2.4). Mirrors CartResponse in the backend.
 *
 * The server prices the cart (T15, T15a; FR-2.2, FR-2.5 to FR-2.10): % off per line, one shipment per seller with its
 * delivery charge, the coupon and the totals, all in integer paise. The browser never calculates money, it only shows it.
 *
 * Browser only: it goes through session.ts, which keeps per-visitor state. A session is created only when
 * something is first written to the cart; just looking at the cart never creates one.
 */

export type StockIssue = "OUT_OF_STOCK" | "REDUCED";

export interface CartLine {
  variantId: number;
  productId: number;
  title: string;
  sku: string;
  size?: string;
  colour?: string;
  imageUrl?: string;
  imageAlt?: string;
  unitPricePaise: number;
  mrpPaise: number;
  /** How far the selling price is below the M.R.P., in whole percent; 0 when there is no discount. */
  percentOff: number;
  quantity: number;
  /** quantity x unit price, in paise, before any coupon. */
  linePricePaise: number;
  /** quantity x M.R.P., in paise. */
  lineMrpPaise: number;
  /** This line's share of the coupon discount, in paise. */
  couponSharePaise: number;
  sellerId: number;
  /** The most the guest can set for this line now: the smaller of stock and the per-line limit. */
  maxQuantity: number;
  stockIssue?: StockIssue;
}

/** One seller's shipment: the lines it holds, its coupon share and its own delivery charge (FR-2.9). */
export interface Shipment {
  sellerId: number;
  sellerName: string;
  variantIds: number[];
  itemsValuePaise: number;
  couponSharePaise: number;
  valueAfterDiscountsPaise: number;
  deliveryChargePaise: number;
  freeDelivery: boolean;
  /** How much more this shipment needs to be delivered free; 0 when it already is. */
  freeDeliveryRemainingPaise: number;
  totalPaise: number;
}

export interface CartTotals {
  mrpTotalPaise: number;
  /** What the lines cost at the selling price, before any coupon. */
  itemsValuePaise: number;
  productDiscountPaise: number;
  couponDiscountPaise: number;
  deliveryPaise: number;
  grandTotalPaise: number;
}

/** The coupon on the cart. When `applied` is false it takes nothing off and `problem` says why (it stays so it can be removed). */
export interface CartCoupon {
  code: string;
  applied: boolean;
  discountPaise: number;
  minOrderPaise: number;
  problem?: { code: string; message: string };
}

export interface Cart {
  items: CartLine[];
  itemCount: number;
  maxQuantityPerLine: number;
  coupon?: CartCoupon;
  shipments: Shipment[];
  totals: CartTotals;
}

const NO_TOTALS: CartTotals = {
  mrpTotalPaise: 0,
  itemsValuePaise: 0,
  productDiscountPaise: 0,
  couponDiscountPaise: 0,
  deliveryPaise: 0,
  grandTotalPaise: 0,
};

/** The cart of a visitor who has none yet. The limit is the server's (decision D-24); the server's own value replaces it as soon as it answers. */
const EMPTY_CART: Cart = { items: [], itemCount: 0, maxQuantityPerLine: 10, shipments: [], totals: NO_TOTALS };

const path = (suffix: string, locale: AppLocale) => `/api/v1/cart${suffix}?lang=${locale}`;

// ---- the item count shown in the header (decision D-27) ----
//
// A tiny store shared by the header and the cart screens. The count is the sum of quantities (Cart.itemCount).
// `undefined` means "not known": before the first answer, or when the cart cannot be read. The header shows
// nothing then, so a failing cart never breaks the header.

let cartCount: number | undefined;
let countVersion = 0;
const countListeners = new Set<() => void>();

function setCartCount(count: number | undefined): void {
  if (count === cartCount) return;
  cartCount = count;
  countListeners.forEach((listener) => listener());
}

/** Every successful answer from the cart is the newest truth; a slower, older header refresh must not overwrite it. */
function publish(cart: Cart): Cart {
  countVersion++;
  setCartCount(cart.itemCount);
  return cart;
}

/** For useSyncExternalStore. */
export function subscribeToCartCount(listener: () => void): () => void {
  countListeners.add(listener);
  return () => {
    countListeners.delete(listener);
  };
}

export function getCartCount(): number | undefined {
  return cartCount;
}

/** The cart was emptied by placing an order: the header shows no count without asking the server again. */
export function clearCartCount(): void {
  countVersion++;
  setCartCount(0);
}

/** Forgets the count (tests, and a session that ended). */
export function resetCartCount(): void {
  countVersion++;
  setCartCount(undefined);
}

/**
 * Reads the count for the header. Asks first whether a session exists (GET /api/v1/session, which never
 * creates one), so a visitor who has never added anything costs no cart request, creates no session
 * and sees no count. Any failure leaves the count as it was (hidden if never known).
 */
export async function refreshCartCount(locale: AppLocale, options: { signal?: AbortSignal } = {}): Promise<void> {
  const started = countVersion;
  try {
    const session = await getSession(options);
    const itemCount = session.active ? (await fetchCart(locale, options)).itemCount : 0;
    if (countVersion === started) setCartCount(itemCount);
  } catch {
    // hide or keep the count; the header must keep working
  }
}

/** The cart, or an empty one when there is no session yet (nothing is created by looking). */
export async function getCart(locale: AppLocale, options: { signal?: AbortSignal } = {}): Promise<Cart> {
  return publish(await fetchCart(locale, options));
}

async function fetchCart(locale: AppLocale, options: { signal?: AbortSignal }): Promise<Cart> {
  try {
    return await apiGet<Cart>("/api/v1/cart", { lang: locale }, { ...options, cache: "no-store" });
  } catch (error) {
    if (error instanceof ApiError && error.code === "SESSION_REQUIRED") {
      resetSessionCache();
      return EMPTY_CART;
    }
    throw error;
  }
}

/** Adds one or more of a variant; adding the same variant again increases its quantity. Rejected, with the cart unchanged, beyond stock or the per-line limit. */
export function addToCart(variantId: number, quantity: number, locale: AppLocale): Promise<Cart> {
  return sendWithSession<Cart>("POST", path("/items", locale), { variantId, quantity }).then(publish);
}

/** Sets the line to exactly this quantity. Safe to repeat. */
export function setCartQuantity(variantId: number, quantity: number, locale: AppLocale): Promise<Cart> {
  return sendWithSession<Cart>("PATCH", path(`/items/${variantId}`, locale), { quantity }).then(publish);
}

export function removeCartItem(variantId: number, locale: AppLocale): Promise<Cart> {
  return sendWithSession<Cart>("DELETE", path(`/items/${variantId}`, locale)).then(publish);
}

/** Puts a coupon on the cart (one per cart; a new one replaces the old). Refused, cart unchanged, with a COUPON_* code that says why. */
export function applyCoupon(code: string, locale: AppLocale): Promise<Cart> {
  return sendWithSession<Cart>("POST", path("/coupon", locale), { code }).then(publish);
}

/** Takes the coupon off. Safe to repeat. */
export function removeCoupon(locale: AppLocale): Promise<Cart> {
  return sendWithSession<Cart>("DELETE", path("/coupon", locale)).then(publish);
}

/** The server's refusal codes the interface has its own wording for (see Cart.errors in the messages). */
export const CART_ERROR_CODES = [
  "OUT_OF_STOCK",
  "INSUFFICIENT_STOCK",
  "QUANTITY_LIMIT_EXCEEDED",
  "CART_FULL",
  "VARIANT_NOT_FOUND",
  "CART_ITEM_NOT_FOUND",
  "CART_EMPTY",
  "RATE_LIMITED",
  "COUPON_NOT_FOUND",
  "COUPON_NOT_YET_VALID",
  "COUPON_EXPIRED",
  "COUPON_MIN_ORDER_NOT_MET",
  "COUPON_USAGE_LIMIT_REACHED",
] as const;
export type CartErrorCode = (typeof CART_ERROR_CODES)[number];

/** Which message to show for a failure: a known refusal, or "network" / "other". */
export function cartErrorKind(error: unknown): CartErrorCode | "network" | "other" {
  if (error instanceof ApiError) {
    return (CART_ERROR_CODES as readonly string[]).includes(error.code) ? (error.code as CartErrorCode) : "other";
  }
  return error instanceof Error && error.name === "NetworkError" ? "network" : "other";
}
