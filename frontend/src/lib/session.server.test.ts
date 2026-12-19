// @vitest-environment node
import { afterEach, describe, expect, it, vi } from "vitest";
import { endSession, ensureSession, getSession, sendWithSession } from "./session";

/**
 * F6: on the server one process serves many visitors, so a module-level CSRF token would be shared
 * between them. Every helper must refuse to run there, before it touches the network or the cache.
 */
describe("session helpers during server rendering (no window)", () => {
  afterEach(() => vi.restoreAllMocks());

  it("really is running without a window", () => {
    expect(typeof window).toBe("undefined");
  });

  it.each([
    ["getSession", () => getSession()],
    ["ensureSession", () => ensureSession()],
    ["sendWithSession", () => sendWithSession("POST", "/api/v1/cart/items", {})],
    ["endSession", () => endSession()],
  ])("%s refuses and makes no request", async (_name, call) => {
    const fetchSpy = vi.spyOn(globalThis, "fetch");

    await expect(call()).rejects.toThrow(/only run in the browser/);
    expect(fetchSpy).not.toHaveBeenCalled();
  });
});
