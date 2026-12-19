import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiGet, buildUrl } from "./api";

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
});

describe("buildUrl", () => {
  it("adds only the parameters that have a value", () => {
    expect(buildUrl("/api/v1/products", { q: "shirt", page: 0, minRating: undefined, brand: "", x: null }, ""))
      .toBe("/api/v1/products?q=shirt&page=0");
  });

  it("repeats array parameters for multi-value filters", () => {
    expect(buildUrl("/api/v1/products", { category: ["fashion", "books"], brand: [3, 7] }, ""))
      .toBe("/api/v1/products?category=fashion&category=books&brand=3&brand=7");
  });

  it("encodes special characters and non-Latin text", () => {
    const url = buildUrl("/api/v1/products", { q: "100% & कुर्ता" }, "");
    expect(url).not.toContain(" ");
    expect(new URL(url, "http://x").searchParams.get("q")).toBe("100% & कुर्ता");
  });

  it("has no query string when there are no parameters", () => {
    expect(buildUrl("/api/v1/products/5", undefined, "")).toBe("/api/v1/products/5");
  });
});

describe("apiGet", () => {
  it("returns the parsed body", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(jsonResponse(200, { totalItems: 3 }));
    await expect(apiGet<{ totalItems: number }>("/api/v1/products", { q: "a" }, { base: "" })).resolves.toEqual({
      totalItems: 3,
    });
  });

  it("asks for JSON and passes the abort signal", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async () => jsonResponse(200, {}));
    const controller = new AbortController();
    await apiGet("/x", undefined, { base: "", signal: controller.signal });
    const init = spy.mock.calls[0][1];
    expect(init?.signal).toBe(controller.signal);
    expect(init?.headers).toMatchObject({ Accept: "application/json" });
  });

  it("turns the backend error body into an ApiError", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      jsonResponse(400, {
        code: "VALIDATION_FAILED",
        message: "Request validation failed",
        correlationId: "abc-12345",
        fieldErrors: [{ field: "size", message: "must be at most 50" }],
      }),
    );
    const error = await apiGet("/api/v1/products", { size: 99 }, { base: "" }).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 400, code: "VALIDATION_FAILED", correlationId: "abc-12345" });
    expect((error as ApiError).fieldErrors).toEqual([{ field: "size", message: "must be at most 50" }]);
  });

  it("copes with an error response that is not JSON (for example a proxy page)", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("<html>Bad gateway</html>", { status: 502 }));
    const error = await apiGet("/x", undefined, { base: "" }).catch((e) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 502, code: "HTTP_ERROR" });
  });

  it("copes with JSON that is not in the expected error shape", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(jsonResponse(500, { oops: true }));
    const error = await apiGet("/x", undefined, { base: "" }).catch((e) => e);
    expect(error).toMatchObject({ status: 500, code: "HTTP_ERROR" });
  });

  it("reports an unreachable server as a NetworkError, not an ApiError", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("fetch failed"));
    const error = await apiGet("/x", undefined, { base: "" }).catch((e) => e);
    expect(error).toBeInstanceOf(NetworkError);
    expect(error).not.toBeInstanceOf(ApiError);
  });

  it("keeps the structured details of a refusal (for example the stock left per line)", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      jsonResponse(409, { code: "INSUFFICIENT_STOCK", message: "x", details: { lines: [{ variantId: 1 }], cartAdjusted: true } }),
    );
    const error = (await apiGet("/x", undefined, { base: "" }).catch((e) => e)) as ApiError;
    expect(error.details).toEqual({ lines: [{ variantId: 1 }], cartAdjusted: true });
  });

  it("asks Next.js to keep an answer for a while only when told to", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async () => jsonResponse(200, {}));
    await apiGet("/x", undefined, { base: "", revalidate: 300 });
    await apiGet("/x", undefined, { base: "" });
    expect((spy.mock.calls[0][1] as { next?: unknown }).next).toEqual({ revalidate: 300 });
    expect(spy.mock.calls[1][1]).not.toHaveProperty("next");
  });
});
