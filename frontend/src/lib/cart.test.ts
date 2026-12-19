import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError } from "./api";
import {
  addToCart,
  applyCoupon,
  cartErrorKind,
  getCart,
  getCartCount,
  refreshCartCount,
  removeCartItem,
  removeCoupon,
  resetCartCount,
  setCartQuantity,
  subscribeToCartCount,
  type Cart,
} from "./cart";
import { resetSessionCache } from "./session";

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const started = (csrf: string) => json(201, { active: true, csrfToken: csrf });
const noTotals = { mrpTotalPaise: 0, itemsValuePaise: 0, productDiscountPaise: 0, couponDiscountPaise: 0, deliveryPaise: 0, grandTotalPaise: 0 };
const cart: Cart = { items: [], itemCount: 0, maxQuantityPerLine: 10, shipments: [], totals: noTotals };

function calls(spy: { mock: { calls: Parameters<typeof fetch>[] } }) {
  return spy.mock.calls.map(([url, init]) => ({
    method: init?.method ?? "GET",
    url: String(url),
    headers: (init?.headers ?? {}) as Record<string, string>,
    body: init?.body as string | undefined,
  }));
}

beforeEach(() => {
  resetSessionCache();
  resetCartCount();
});
afterEach(() => vi.restoreAllMocks());

describe("getCart", () => {
  it("reads the cart in the visitor's language without starting a session", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, cart));
    expect(await getCart("hi")).toEqual(cart);
    expect(calls(spy)).toHaveLength(1);
    expect(calls(spy)[0]).toMatchObject({ method: "GET", url: "/api/v1/cart?lang=hi" });
  });

  it("shows an empty cart, and creates nothing, when there is no session", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValue(json(401, { code: "SESSION_REQUIRED", message: "A session is required." }));
    const result = await getCart("en");
    expect(result.items).toEqual([]);
    expect(result.itemCount).toBe(0);
    expect(calls(spy).map((c) => c.method)).toEqual(["GET"]); // looking never starts a session
  });

  it("lets other failures through", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(500, { code: "INTERNAL_ERROR", message: "boom" }));
    await expect(getCart("en")).rejects.toMatchObject({ status: 500 });
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    await expect(getCart("en")).rejects.toBeInstanceOf(NetworkError);
  });
});

describe("changing the cart", () => {
  it("add starts a session on first use and sends the CSRF token and the variant", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(started("tok")).mockResolvedValueOnce(json(200, cart));
    await addToCart(11, 2, "en");
    const [session, add] = calls(spy);
    expect(session).toMatchObject({ method: "POST", url: "/api/v1/session" });
    expect(add).toMatchObject({ method: "POST", url: "/api/v1/cart/items?lang=en" });
    expect(add.headers["X-CSRF-Token"]).toBe("tok");
    expect(JSON.parse(add.body ?? "")).toEqual({ variantId: 11, quantity: 2 });
  });

  it("sets an absolute quantity with PATCH", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(started("t")).mockResolvedValueOnce(json(200, cart));
    await setCartQuantity(11, 4, "hi");
    expect(calls(spy)[1]).toMatchObject({ method: "PATCH", url: "/api/v1/cart/items/11?lang=hi" });
    expect(JSON.parse(calls(spy)[1].body ?? "")).toEqual({ quantity: 4 });
  });

  it("removes a line with DELETE and no body", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(started("t")).mockResolvedValueOnce(json(200, cart));
    await removeCartItem(11, "en");
    expect(calls(spy)[1]).toMatchObject({ method: "DELETE", url: "/api/v1/cart/items/11?lang=en" });
    expect(calls(spy)[1].body).toBeUndefined();
  });

  it("recovers once when the session has expired", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("old"))
      .mockResolvedValueOnce(json(401, { code: "SESSION_REQUIRED", message: "no" }))
      .mockResolvedValueOnce(started("new"))
      .mockResolvedValueOnce(json(200, cart));
    await addToCart(1, 1, "en");
    expect(calls(spy)[3].headers["X-CSRF-Token"]).toBe("new");
  });

  it("passes a refusal on, so the page can explain it", async () => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("t"))
      .mockResolvedValueOnce(json(409, { code: "INSUFFICIENT_STOCK", message: "Only 3 in stock." }));
    await expect(addToCart(1, 9, "en")).rejects.toMatchObject({ status: 409, code: "INSUFFICIENT_STOCK" });
  });
});

describe("coupons", () => {
  it("applies a code with POST, the CSRF token and the code in the body, and returns the priced cart", async () => {
    const priced: Cart = { ...cart, coupon: { code: "SAVE10", applied: true, discountPaise: 5000, minOrderPaise: 0 } };
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(started("tok")).mockResolvedValueOnce(json(200, priced));
    expect(await applyCoupon("save10", "hi")).toEqual(priced);
    expect(calls(spy)[1]).toMatchObject({ method: "POST", url: "/api/v1/cart/coupon?lang=hi" });
    expect(calls(spy)[1].headers["X-CSRF-Token"]).toBe("tok");
    expect(JSON.parse(calls(spy)[1].body ?? "")).toEqual({ code: "save10" });
  });

  it("passes a refusal on with its code, so the page can say why", async () => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("t"))
      .mockResolvedValueOnce(json(422, { code: "COUPON_EXPIRED", message: "This coupon has expired." }));
    await expect(applyCoupon("OLDDEAL", "en")).rejects.toMatchObject({ status: 422, code: "COUPON_EXPIRED" });
  });

  it("removes the coupon with DELETE and no body", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(started("t")).mockResolvedValueOnce(json(200, cart));
    await removeCoupon("en");
    expect(calls(spy)[1]).toMatchObject({ method: "DELETE", url: "/api/v1/cart/coupon?lang=en" });
    expect(calls(spy)[1].body).toBeUndefined();
  });

  it("updates the header count from the answer", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(started("t")).mockResolvedValueOnce(json(200, { ...cart, itemCount: 4 }));
    await applyCoupon("SAVE10", "en");
    expect(getCartCount()).toBe(4);
  });
});

describe("cartErrorKind", () => {
  it.each([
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
  ])(
    "recognises %s",
    (code) => {
      expect(cartErrorKind(new ApiError(409, { code, message: "x" }))).toBe(code);
    },
  );

  it("treats any other server answer as 'other', a lost connection as 'network', and anything else as 'other'", () => {
    expect(cartErrorKind(new ApiError(500, { code: "INTERNAL_ERROR", message: "x" }))).toBe("other");
    expect(cartErrorKind(new NetworkError(new TypeError("offline")))).toBe("network");
    expect(cartErrorKind(new Error("nope"))).toBe("other");
    expect(cartErrorKind("text")).toBe("other");
  });
});

describe("the header's cart count (sum of quantities)", () => {
  const threeItems: Cart = { ...cart, itemCount: 3 };

  it("is unknown until something answers", () => {
    expect(getCartCount()).toBeUndefined();
  });

  it("is 0 for a visitor with no session, and asks nothing but the session, creating nothing", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, { active: false }));
    await refreshCartCount("en");
    expect(getCartCount()).toBe(0);
    expect(calls(spy).map((c) => `${c.method} ${c.url}`)).toEqual(["GET /api/v1/session"]);
  });

  it("is the cart's item count for a visitor with a session", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(json(200, { active: true, csrfToken: "t" }))
      .mockResolvedValueOnce(json(200, threeItems));
    await refreshCartCount("hi");
    expect(getCartCount()).toBe(3);
    expect(calls(spy).map((c) => `${c.method} ${c.url}`)).toEqual(["GET /api/v1/session", "GET /api/v1/cart?lang=hi"]);
  });

  it("stays unknown, without throwing, when the session call fails", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    await expect(refreshCartCount("en")).resolves.toBeUndefined();
    expect(getCartCount()).toBeUndefined();
  });

  it("stays unknown, without throwing, when the cart call fails", async () => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(json(200, { active: true, csrfToken: "t" }))
      .mockResolvedValueOnce(json(500, { code: "INTERNAL_ERROR", message: "boom" }));
    await expect(refreshCartCount("en")).resolves.toBeUndefined();
    expect(getCartCount()).toBeUndefined();
  });

  it("keeps the last known count when a later refresh fails", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(json(200, threeItems));
    await getCart("en");
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    await refreshCartCount("en");
    expect(getCartCount()).toBe(3);
  });

  it("follows every successful add, change and remove, and reading the cart", async () => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("t"))
      .mockResolvedValueOnce(json(200, { ...cart, itemCount: 2 }))
      .mockResolvedValueOnce(json(200, { ...cart, itemCount: 5 }))
      .mockResolvedValueOnce(json(200, { ...cart, itemCount: 4 }))
      .mockResolvedValueOnce(json(200, { ...cart, itemCount: 7 }));
    await addToCart(1, 2, "en");
    expect(getCartCount()).toBe(2);
    await setCartQuantity(1, 5, "en");
    expect(getCartCount()).toBe(5);
    await removeCartItem(2, "en");
    expect(getCartCount()).toBe(4);
    await getCart("en");
    expect(getCartCount()).toBe(7);
  });

  it("is not changed by a refused change", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(json(200, threeItems));
    await getCart("en");
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("t"))
      .mockResolvedValueOnce(json(409, { code: "INSUFFICIENT_STOCK", message: "no" }));
    await expect(addToCart(1, 9, "en")).rejects.toMatchObject({ code: "INSUFFICIENT_STOCK" });
    expect(getCartCount()).toBe(3);
  });

  it("does not let a slow, older refresh overwrite a newer answer", async () => {
    let finishSession!: (r: Response) => void;
    vi.spyOn(globalThis, "fetch").mockImplementation((input) => {
      if (String(input) === "/api/v1/session") return new Promise<Response>((resolve) => (finishSession = resolve));
      return Promise.resolve(json(200, { ...cart, itemCount: 1 }));
    });
    const refreshing = refreshCartCount("en"); // waits for the session answer
    await getCart("en"); // a newer answer arrives first: 1 item
    finishSession(json(200, { active: false }));
    await refreshing; // would say 0, but is older
    expect(getCartCount()).toBe(1);
  });

  it("tells listeners only when the count changes, and stops after they unsubscribe", async () => {
    const listener = vi.fn();
    const stop = subscribeToCartCount(listener);
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => json(200, threeItems));
    await getCart("en");
    await getCart("en"); // same count: no notice
    expect(listener).toHaveBeenCalledTimes(1);
    stop();
    resetCartCount();
    expect(listener).toHaveBeenCalledTimes(1);
  });
});
