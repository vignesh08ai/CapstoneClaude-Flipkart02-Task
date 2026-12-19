import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError } from "./api";
import { addToCart, cartErrorKind, getCart, removeCartItem, setCartQuantity, type Cart } from "./cart";
import { resetSessionCache } from "./session";

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const started = (csrf: string) => json(201, { active: true, csrfToken: csrf });
const cart: Cart = { items: [], itemCount: 0, maxQuantityPerLine: 10 };

function calls(spy: { mock: { calls: Parameters<typeof fetch>[] } }) {
  return spy.mock.calls.map(([url, init]) => ({
    method: init?.method ?? "GET",
    url: String(url),
    headers: (init?.headers ?? {}) as Record<string, string>,
    body: init?.body as string | undefined,
  }));
}

beforeEach(() => resetSessionCache());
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

describe("cartErrorKind", () => {
  it.each(["OUT_OF_STOCK", "INSUFFICIENT_STOCK", "QUANTITY_LIMIT_EXCEEDED", "CART_FULL", "VARIANT_NOT_FOUND", "CART_ITEM_NOT_FOUND"])(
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
