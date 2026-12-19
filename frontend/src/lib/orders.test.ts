import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError } from "./api";
import { getCartCount, resetCartCount, subscribeToCartCount } from "./cart";
import {
  checkField,
  classifyFailure,
  fieldFromPath,
  getOrder,
  newIdempotencyKey,
  normalisePhone,
  placeOrder,
  type FieldName,
  type OrderRequestBody,
} from "./orders";
import { resetSessionCache } from "./session";
import { orderFixture } from "@/test/fixtures";

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

const body: OrderRequestBody = {
  expectedTotalPaise: 293700,
  contact: { name: "Asha Verma", phone: "9876543210", email: "asha@example.in" },
  address: { line1: "12 MG Road", city: "Pune", state: "Maharashtra", pin: "411001" },
  payment: { method: "COD" },
};

beforeEach(() => resetSessionCache());
afterEach(() => vi.restoreAllMocks());

describe("newIdempotencyKey", () => {
  it("is 32 hexadecimal characters, which the server accepts (16 to 64 letters, digits, - or _)", () => {
    const key = newIdempotencyKey();
    expect(key).toMatch(/^[0-9a-f]{32}$/);
  });

  it("differs every time", () => {
    const keys = new Set(Array.from({ length: 200 }, newIdempotencyKey));
    expect(keys.size).toBe(200);
  });

  it("does not need crypto.randomUUID, which is missing on a page served over plain http", () => {
    const original = crypto.randomUUID;
    Object.defineProperty(crypto, "randomUUID", { value: undefined, configurable: true });
    try {
      expect(newIdempotencyKey()).toMatch(/^[0-9a-f]{32}$/);
    } finally {
      Object.defineProperty(crypto, "randomUUID", { value: original, configurable: true });
    }
  });
});

describe("normalisePhone", () => {
  it.each([
    ["9876543210", "9876543210"],
    ["98765 43210", "9876543210"],
    ["98765-43210", "9876543210"],
    ["+91 98765 43210", "9876543210"],
    ["+919876543210", "9876543210"],
    ["919876543210", "9876543210"],
    ["09876543210", "9876543210"],
    ["(98765) 43210", "9876543210"],
    ["12345", "12345"],
    ["abc", "abc"],
  ])("%s becomes %s", (typed, expected) => {
    expect(normalisePhone(typed)).toBe(expected);
  });
});

describe("checkField", () => {
  const cases: [FieldName, string, string | undefined][] = [
    ["name", "Asha Verma", undefined],
    ["name", "", "required"],
    ["name", "   ", "required"],
    ["name", "A", "tooShort"],
    ["name", "N".repeat(81), "tooLong"],
    ["name", "Asha\nVerma", "badCharacters"],
    ["phone", "9876543210", undefined],
    ["phone", "+91 98765 43210", undefined],
    ["phone", "5876543210", "phone"],
    ["phone", "98765", "phone"],
    ["phone", "98765abcde", "phone"],
    ["phone", "", "required"],
    ["email", "asha@example.in", undefined],
    ["email", " asha@example.in ", undefined],
    ["email", "asha@example", "email"],
    ["email", "asha example.in", "email"],
    ["email", "a".repeat(250) + "@example.in", "email"],
    ["email", "", "required"],
    ["line1", "12 MG Road", undefined],
    ["line1", "12", "tooShort"],
    ["line1", "", "required"],
    ["line1", "x".repeat(121), "tooLong"],
    ["line2", "", undefined],
    ["line2", "Flat 4B", undefined],
    ["line2", "x".repeat(121), "tooLong"],
    ["landmark", "", undefined],
    ["landmark", "x".repeat(81), "tooLong"],
    ["city", "Pune", undefined],
    ["city", "P", "tooShort"],
    ["state", "Maharashtra", undefined],
    ["state", "", "required"],
    ["pin", "411001", undefined],
    ["pin", " 411001 ", undefined],
    ["pin", "011001", "pin"],
    ["pin", "41100", "pin"],
    ["pin", "4110011", "pin"],
    ["pin", "41100A", "pin"],
    ["pin", "", "required"],
  ];
  it.each(cases)("%s %j gives %s", (field, value, expected) => {
    expect(checkField(field, value)).toBe(expected);
  });
});

describe("fieldFromPath", () => {
  it("maps the server's field paths to the form's fields", () => {
    expect(fieldFromPath("address.pin")).toBe("pin");
    expect(fieldFromPath("contact.phone")).toBe("phone");
    expect(fieldFromPath("contact.email")).toBe("email");
    expect(fieldFromPath("contact.name")).toBe("name");
    expect(fieldFromPath("address.line1")).toBe("line1");
    expect(fieldFromPath("address.line2")).toBe("line2");
    expect(fieldFromPath("address.landmark")).toBe("landmark");
    expect(fieldFromPath("address.city")).toBe("city");
    expect(fieldFromPath("address.state")).toBe("state");
    expect(fieldFromPath("payment.token")).toBeUndefined();
  });
});

describe("classifyFailure", () => {
  const api = (code: string, extra: Record<string, unknown> = {}) => new ApiError(409, { code, message: code, ...extra });

  it("knows a changed price and its new total", () => {
    expect(classifyFailure(api("PRICE_CHANGED", { details: { currentTotalPaise: 5 } }))).toEqual({ kind: "priceChanged", currentTotalPaise: 5 });
    expect(classifyFailure(api("PRICE_CHANGED"))).toEqual({ kind: "priceChanged", currentTotalPaise: undefined });
  });

  it("lists the short lines and ignores nonsense in the details", () => {
    const line = { variantId: 1, title: "A", requested: 3, available: 1, action: "REDUCED" };
    expect(classifyFailure(api("INSUFFICIENT_STOCK", { details: { lines: [line, 7, null, { title: 1 }] } }))).toEqual({ kind: "stock", lines: [line] });
    expect(classifyFailure(api("INSUFFICIENT_STOCK", { details: { lines: "x" } }))).toEqual({ kind: "stock", lines: [] });
    expect(classifyFailure(api("INSUFFICIENT_STOCK"))).toEqual({ kind: "stock", lines: [] });
  });

  it("knows coupon and payment refusals", () => {
    expect(classifyFailure(api("COUPON_EXPIRED"))).toEqual({ kind: "coupon", code: "COUPON_EXPIRED" });
    for (const code of ["PAYMENT_DECLINED", "PAYMENT_INSUFFICIENT_FUNDS", "PAYMENT_TIMEOUT"] as const) {
      expect(classifyFailure(api(code))).toEqual({ kind: "payment", code });
    }
  });

  it("maps the server's invalid fields to the form's fields and drops the ones the form does not have", () => {
    const error = api("VALIDATION_FAILED", { fieldErrors: [{ field: "address.pin", message: "bad" }, { field: "payment.token", message: "bad" }, { field: "contact.phone", message: "bad" }] });
    expect(classifyFailure(error)).toEqual({ kind: "validation", fields: { pin: "bad", phone: "bad" } });
  });

  it("knows an empty cart, the rate limit, a lost session, the network, and everything else", () => {
    expect(classifyFailure(api("CART_EMPTY"))).toEqual({ kind: "cartEmpty" });
    expect(classifyFailure(api("RATE_LIMITED"))).toEqual({ kind: "rateLimited" });
    expect(classifyFailure(api("SESSION_REQUIRED"))).toEqual({ kind: "session" });
    expect(classifyFailure(api("ORDER_NOT_SAVED"))).toEqual({ kind: "other" });
    expect(classifyFailure(new NetworkError(new Error("offline")))).toEqual({ kind: "network" });
    expect(classifyFailure(new Error("boom"))).toEqual({ kind: "other" });
    expect(classifyFailure("text")).toEqual({ kind: "other" });
  });
});

describe("placeOrder", () => {
  it("posts the order with the CSRF token, the Idempotency-Key and the language, and returns the order", async () => {
    const calls: { url: string; init: RequestInit }[] = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      calls.push({ url: String(input), init: init as RequestInit });
      return String(input) === "/api/v1/session" ? json(201, { active: true, csrfToken: "csrf-1" }) : json(201, orderFixture());
    });
    const order = await placeOrder(body, "k".repeat(32), "hi");
    expect(order.orderId).toBe("SF-7K3Q-9XM2-4TBD");
    const post = calls.find((c) => c.url.startsWith("/api/v1/orders"))!;
    expect(post.url).toBe("/api/v1/orders?lang=hi");
    const headers = post.init.headers as Record<string, string>;
    expect(headers["Idempotency-Key"]).toBe("k".repeat(32));
    expect(headers["X-CSRF-Token"]).toBe("csrf-1");
    expect(JSON.parse(String(post.init.body))).toEqual(body);
  });

  it("empties the header's cart count once the order is placed", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      String(input) === "/api/v1/session" ? json(201, { active: true, csrfToken: "c" }) : json(201, orderFixture()),
    );
    const heard: (number | undefined)[] = [];
    const stop = subscribeToCartCount(() => heard.push(getCartCount()));
    await placeOrder(body, "k".repeat(32), "en");
    stop();
    expect(getCartCount()).toBe(0);
    expect(heard).toContain(0);
    resetCartCount();
  });

  it("keeps the header count when the order is refused", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      String(input) === "/api/v1/session" ? json(201, { active: true, csrfToken: "c" }) : json(402, { code: "PAYMENT_DECLINED", message: "no" }),
    );
    await expect(placeOrder(body, "k".repeat(32), "en")).rejects.toMatchObject({ code: "PAYMENT_DECLINED" });
    expect(getCartCount()).toBeUndefined();
  });

  it("retries once with a fresh session after a stale CSRF token, and sends the SAME Idempotency-Key again", async () => {
    const keys: string[] = [];
    let session = 0;
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url === "/api/v1/session") return json(201, { active: true, csrfToken: `csrf-${++session}` });
      keys.push((init?.headers as Record<string, string>)["Idempotency-Key"]);
      return session === 1 ? json(403, { code: "CSRF_INVALID", message: "x" }) : json(201, orderFixture());
    });
    await placeOrder(body, "same-key-for-one-attempt", "en");
    expect(keys).toEqual(["same-key-for-one-attempt", "same-key-for-one-attempt"]);
  });
});

describe("getOrder", () => {
  it("reads an order without creating a session", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, orderFixture()));
    expect((await getOrder("SF-7K3Q-9XM2-4TBD"))?.orderId).toBe("SF-7K3Q-9XM2-4TBD");
    expect(spy).toHaveBeenCalledTimes(1);
    expect(String(spy.mock.calls[0][0])).toBe("/api/v1/orders/SF-7K3Q-9XM2-4TBD");
  });

  it("gives undefined for an order that is not this session's, or when there is no session", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    spy.mockResolvedValueOnce(json(404, { code: "ORDER_NOT_FOUND", message: "Order not found" }));
    expect(await getOrder("SF-AAAA-AAAA-AAAA")).toBeUndefined();
    spy.mockResolvedValueOnce(json(401, { code: "SESSION_REQUIRED", message: "A session is required." }));
    expect(await getOrder("SF-AAAA-AAAA-AAAA")).toBeUndefined();
  });

  it("lets other failures through so the page can offer a retry", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(500, { code: "INTERNAL_ERROR", message: "x" }));
    await expect(getOrder("SF-AAAA-AAAA-AAAA")).rejects.toMatchObject({ code: "INTERNAL_ERROR" });
  });

  it("encodes what it was given, so the address cannot be changed by the id", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(404, { code: "ORDER_NOT_FOUND", message: "x" }));
    await getOrder("../session?x=1");
    expect(String(spy.mock.calls[0][0])).toBe("/api/v1/orders/..%2Fsession%3Fx%3D1");
  });
});
