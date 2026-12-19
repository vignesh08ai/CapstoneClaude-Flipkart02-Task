import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from "vitest";
import { ApiError } from "./api";
import { endSession, ensureSession, getSession, resetSessionCache, sendWithSession } from "./session";

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const started = (csrf: string) => json(201, { active: true, csrfToken: csrf, expiresAt: "2027-01-18T00:00:00Z" });
const staleCsrf = () => json(403, { code: "CSRF_INVALID", message: "bad token" });
const noSession = () => json(401, { code: "SESSION_REQUIRED", message: "no session" });

/** Every fetch call as [method, url, headers]. */
function calls(spy: MockInstance<typeof fetch>) {
  return spy.mock.calls.map(([url, init]) => ({
    method: init?.method ?? "GET",
    url: String(url),
    headers: (init?.headers ?? {}) as Record<string, string>,
  }));
}

beforeEach(() => resetSessionCache());
afterEach(() => vi.restoreAllMocks());

describe("getSession", () => {
  it("reports no session without creating one", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, { active: false }));
    expect(await getSession()).toEqual({ active: false });
    expect(calls(spy).map((c) => c.method)).toEqual(["GET"]);
  });

  it("remembers the CSRF token of an existing session", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(json(200, { active: true, csrfToken: "tok-1" }));
    await getSession();
    expect(await ensureSession()).toBe("tok-1");
    expect(spy).toHaveBeenCalledTimes(1); // no second request needed
  });
});

describe("ensureSession", () => {
  it("starts a session on first use and then reuses it", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(started("tok-A"));
    expect(await ensureSession()).toBe("tok-A");
    expect(await ensureSession()).toBe("tok-A");
    expect(calls(spy)).toHaveLength(1);
    expect(calls(spy)[0]).toMatchObject({ method: "POST" });
  });

  it("shares one request between calls made at the same moment", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(started("tok-B"));
    const tokens = await Promise.all([ensureSession(), ensureSession(), ensureSession()]);
    expect(tokens).toEqual(["tok-B", "tok-B", "tok-B"]);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("can try again after a failure", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockRejectedValueOnce(new TypeError("offline"))
      .mockResolvedValueOnce(started("tok-C"));
    await expect(ensureSession()).rejects.toThrow();
    expect(await ensureSession()).toBe("tok-C");
    expect(spy).toHaveBeenCalledTimes(2);
  });

  it("refuses a response without a CSRF token", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(201, { active: true }));
    await expect(ensureSession()).rejects.toThrow(/CSRF/);
  });
});

describe("sendWithSession", () => {
  it("starts a session, then sends the CSRF token and JSON body", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("tok-D"))
      .mockResolvedValueOnce(json(200, { ok: true }));

    const result = await sendWithSession<{ ok: boolean }>("POST", "/api/v1/cart/items", { variantId: 5, quantity: 2 });

    expect(result).toEqual({ ok: true });
    const [start, change] = calls(spy);
    expect(start).toMatchObject({ method: "POST", url: "/api/v1/session" });
    expect(change).toMatchObject({ method: "POST", url: "/api/v1/cart/items" });
    expect(change.headers["X-CSRF-Token"]).toBe("tok-D");
    expect(change.headers["Content-Type"]).toBe("application/json");
    expect((spy.mock.calls[1][1] as RequestInit).body).toBe(JSON.stringify({ variantId: 5, quantity: 2 }));
  });

  it("passes the idempotency key through", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("tok-E"))
      .mockResolvedValueOnce(json(201, {}));
    await sendWithSession("POST", "/api/v1/orders", {}, { idempotencyKey: "3f2b8c1e-aaaa-4bbb-8ccc-1234567890ab" });
    expect(calls(spy)[1].headers["Idempotency-Key"]).toBe("3f2b8c1e-aaaa-4bbb-8ccc-1234567890ab");
  });

  it("does not start a second session for later requests", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("tok-F"))
      // a fresh Response each time: a body can only be read once
      .mockImplementation(() => Promise.resolve(json(200, {})));
    await sendWithSession("PUT", "/a", {});
    await sendWithSession("PUT", "/b", {});
    expect(calls(spy).filter((c) => c.url === "/api/v1/session")).toHaveLength(1);
  });

  it("starts a fresh session and retries once when the server says the token is stale", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("old")) // first session
      .mockResolvedValueOnce(staleCsrf()) // server no longer accepts it
      .mockResolvedValueOnce(started("new")) // fresh session
      .mockResolvedValueOnce(json(200, { done: true })); // retry succeeds

    await expect(sendWithSession("POST", "/api/v1/cart/items", {})).resolves.toEqual({ done: true });
    const sent = calls(spy);
    expect(sent[1].headers["X-CSRF-Token"]).toBe("old");
    expect(sent[3].headers["X-CSRF-Token"]).toBe("new");
  });

  it("also recovers when the session has expired", async () => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("a"))
      .mockResolvedValueOnce(noSession())
      .mockResolvedValueOnce(started("b"))
      .mockResolvedValueOnce(json(200, { done: true }));
    await expect(sendWithSession("DELETE", "/api/v1/cart/items/1")).resolves.toEqual({ done: true });
  });

  it("gives up after one retry instead of looping", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("a"))
      .mockResolvedValueOnce(staleCsrf())
      .mockResolvedValueOnce(started("b"))
      .mockResolvedValueOnce(staleCsrf());
    await expect(sendWithSession("POST", "/x", {})).rejects.toMatchObject({ code: "CSRF_INVALID" });
    expect(spy).toHaveBeenCalledTimes(4);
  });

  it("does not retry ordinary errors such as a validation failure", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("a"))
      .mockResolvedValueOnce(json(409, { code: "INSUFFICIENT_STOCK", message: "Only 2 left" }));
    const error = await sendWithSession("POST", "/api/v1/cart/items", {}).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 409, code: "INSUFFICIENT_STOCK" });
    expect(spy).toHaveBeenCalledTimes(2);
  });

  it("returns nothing for a 204 response", async () => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("a"))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    await expect(sendWithSession("DELETE", "/x")).resolves.toBeUndefined();
  });
});

describe("endSession", () => {
  it("does nothing when there is no session", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, { active: false }));
    await endSession();
    expect(calls(spy).map((c) => c.method)).toEqual(["GET"]);
  });

  it("deletes the session with the CSRF token and forgets it", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(started("tok-G"))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    await ensureSession();
    await endSession();
    expect(calls(spy)[1]).toMatchObject({ method: "DELETE", url: "/api/v1/session" });
    expect(calls(spy)[1].headers["X-CSRF-Token"]).toBe("tok-G");

    // the cache was cleared, so the next change request starts a new session
    spy.mockResolvedValueOnce(started("tok-H"));
    expect(await ensureSession()).toBe("tok-H");
  });
});
