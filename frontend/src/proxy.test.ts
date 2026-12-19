// @vitest-environment node
import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import proxy, { backendUrl, config } from "./proxy";

const call = (url: string, init?: ConstructorParameters<typeof NextRequest>[1]) =>
  proxy(new NextRequest(`http://localhost:3000${url}`, init));

/** Where the response says the request was forwarded to, or null when it was not forwarded. */
const forwardedTo = (response: Response) => response.headers.get("x-middleware-rewrite");

afterEach(() => vi.unstubAllEnvs());

describe("backend address (F10)", () => {
  it("defaults to the local backend", () => {
    vi.stubEnv("BACKEND_URL", "");
    delete process.env.BACKEND_URL;
    expect(backendUrl()).toBe("http://localhost:8080");
  });

  it("is read on every call, so it can change without rebuilding", () => {
    vi.stubEnv("BACKEND_URL", "http://first.internal:8080");
    expect(backendUrl()).toBe("http://first.internal:8080");
    vi.stubEnv("BACKEND_URL", "http://second.internal:9090");
    expect(backendUrl()).toBe("http://second.internal:9090");
  });
});

describe("forwarding /api to the backend", () => {
  it("forwards the path and the query string", () => {
    vi.stubEnv("BACKEND_URL", "http://backend.internal:9000");
    expect(forwardedTo(call("/api/v1/products?q=kurta&size=2"))).toBe(
      "http://backend.internal:9000/api/v1/products?q=kurta&size=2",
    );
  });

  it("keeps Hindi search text intact", () => {
    vi.stubEnv("BACKEND_URL", "http://backend.internal:9000");
    const target = forwardedTo(call("/api/v1/products?q=%E0%A4%95%E0%A5%81%E0%A4%B0%E0%A5%8D%E0%A4%A4%E0%A4%BE"));
    expect(new URL(target!).searchParams.get("q")).toBe("कुर्ता");
  });

  it("forwards every method, not only GET", () => {
    vi.stubEnv("BACKEND_URL", "http://backend.internal:9000");
    for (const method of ["POST", "PUT", "PATCH", "DELETE"]) {
      expect(forwardedTo(call("/api/v1/session", { method })), method).toBe("http://backend.internal:9000/api/v1/session");
    }
  });

  it("forwards the bare /api path too", () => {
    vi.stubEnv("BACKEND_URL", "http://backend.internal:9000");
    expect(forwardedTo(call("/api"))).toBe("http://backend.internal:9000/api");
  });

  it("does not forward lookalike paths such as /apiary", () => {
    expect(forwardedTo(call("/apiary"))).toBeNull();
    expect(forwardedTo(call("/en/api"))).toBeNull();
  });

  it("cannot be tricked into reaching another host", () => {
    vi.stubEnv("BACKEND_URL", "http://backend.internal:9000");
    // a path that looks like a full address must stay a path on the backend
    expect(forwardedTo(call("/api//evil.example.com/steal"))).toMatch(/^http:\/\/backend\.internal:9000\//);
    expect(new URL(forwardedTo(call("/api/@evil.example.com"))!).host).toBe("backend.internal:9000");
  });
});

describe("language handling for pages", () => {
  it("sends the home page to the default language", () => {
    const response = call("/");
    expect(response.status).toBe(307);
    expect(response.headers.get("location")).toBe("http://localhost:3000/en");
  });

  it("sends a visitor who prefers Hindi to the Hindi site", () => {
    const response = call("/", { headers: { "accept-language": "hi-IN,hi;q=0.9" } });
    expect(response.headers.get("location")).toBe("http://localhost:3000/hi");
  });

  it("leaves a language-prefixed page alone", () => {
    const response = call("/hi/search?q=a");
    expect(response.status).toBe(200);
    expect(forwardedTo(response)).toBeNull();
  });

  it("puts a page without a language under the default one", () => {
    expect(call("/search").headers.get("location")).toBe("http://localhost:3000/en/search");
  });
});

describe("what the proxy applies to", () => {
  const matcher = new RegExp(`^${config.matcher}$`);

  it("includes pages and the API", () => {
    for (const path of ["/", "/en", "/hi/search", "/api/v1/products"]) {
      expect(matcher.test(path), path).toBe(true);
    }
  });

  it("skips Next internals and files with an extension", () => {
    for (const path of ["/_next/static/chunk.js", "/_vercel/insights", "/favicon.ico", "/robots.txt"]) {
      expect(matcher.test(path), path).toBe(false);
    }
  });
});
