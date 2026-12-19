import { ApiError, apiGet } from "./api";
import { getSession, resetSessionCache, sendWithSession } from "./session";
import type { AppLocale } from "@/i18n/routing";

/**
 * Guest cart client (T17, FR-2.1, FR-2.3, FR-2.4). Mirrors CartResponse in the backend.
 *
 * There are deliberately no totals: pricing, discounts, delivery charges and coupons are on hold (T15, T15a).
 * Each line carries only the catalogue unit price and quantity x price, in integer paise.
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
  quantity: number;
  /** quantity x unit price, in paise. A line amount, not a payable total. */
  linePricePaise: number;
  /** The most the guest can set for this line now: the smaller of stock and the per-line limit. */
  maxQuantity: number;
  stockIssue?: StockIssue;
}

export interface Cart {
  items: CartLine[];
  itemCount: number;
  maxQuantityPerLine: number;
}

/** The cart of a visitor who has none yet. The limit is the server's (decision D-24); the server's own value replaces it as soon as it answers. */
const EMPTY_CART: Cart = { items: [], itemCount: 0, maxQuantityPerLine: 10 };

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

/** The server's refusal codes the interface has its own wording for (see Cart.errors in the messages). */
export const CART_ERROR_CODES = [
  "OUT_OF_STOCK",
  "INSUFFICIENT_STOCK",
  "QUANTITY_LIMIT_EXCEEDED",
  "CART_FULL",
  "VARIANT_NOT_FOUND",
  "CART_ITEM_NOT_FOUND",
] as const;
export type CartErrorCode = (typeof CART_ERROR_CODES)[number];

/** Which message to show for a failure: a known refusal, or "network" / "other". */
export function cartErrorKind(error: unknown): CartErrorCode | "network" | "other" {
  if (error instanceof ApiError) {
    return (CART_ERROR_CODES as readonly string[]).includes(error.code) ? (error.code as CartErrorCode) : "other";
  }
  return error instanceof Error && error.name === "NetworkError" ? "network" : "other";
}
