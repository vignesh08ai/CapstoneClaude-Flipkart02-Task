import { afterEach, describe, expect, it, vi } from "vitest";
import {
  hasActiveFilters,
  isShowableImage,
  parseFilters,
  searchProducts,
  toApiParams,
  toUrlParams,
  type SearchFilters,
} from "./catalogue";

const none: SearchFilters = { category: [], brand: [], page: 1 };

afterEach(() => vi.restoreAllMocks());

describe("parseFilters", () => {
  it("gives defaults for an empty address", () => {
    expect(parseFilters({})).toEqual({
      q: undefined, category: [], brand: [], minPrice: undefined, maxPrice: undefined,
      minRating: undefined, sort: undefined, page: 1,
    });
  });

  it("reads every filter", () => {
    const f = parseFilters({
      q: "  shoe ", category: ["fashion", "books"], brand: ["3", "7"], minPrice: "100", maxPrice: "999",
      minRating: "4", sort: "price_asc", page: "3",
    });
    expect(f).toEqual({
      q: "shoe", category: ["fashion", "books"], brand: [3, 7], minPrice: 100, maxPrice: 999,
      minRating: 4, sort: "price_asc", page: 3,
    });
  });

  it("uses the first value of a repeated single-value parameter and cuts the keyword to 100 characters", () => {
    expect(parseFilters({ q: ["a".repeat(150), "b"], sort: ["rating", "newest"] })).toMatchObject({
      q: "a".repeat(100), sort: "rating",
    });
  });

  it("drops values the backend would reject, so a hand-edited address cannot cause an error", () => {
    const f = parseFilters({
      q: "   ", category: ["Bad Slug!", "ok-1", "ok-1", "x".repeat(41)], brand: ["abc", "-1", "5"],
      minPrice: "-5", maxPrice: "1.5", minRating: "9", sort: "cheapest", page: "0",
    });
    expect(f).toEqual({
      q: undefined, category: ["ok-1"], brand: [5], minPrice: undefined, maxPrice: undefined,
      minRating: undefined, sort: undefined, page: 1,
    });
  });

  it("ignores a rating of 0 and prices that are absurdly large", () => {
    expect(parseFilters({ minRating: "0", minPrice: "99999999" })).toMatchObject({ minRating: undefined, minPrice: undefined });
  });

  it("swaps a minimum price that is above the maximum", () => {
    expect(parseFilters({ minPrice: "900", maxPrice: "100" })).toMatchObject({ minPrice: 100, maxPrice: 900 });
  });

  it("keeps at most 10 categories and 20 brands", () => {
    const f = parseFilters({
      category: Array.from({ length: 15 }, (_, i) => `c${i}`),
      brand: Array.from({ length: 30 }, (_, i) => String(i)),
    });
    expect(f.category).toHaveLength(10);
    expect(f.brand).toHaveLength(20);
  });
});

describe("toApiParams", () => {
  it("turns whole rupees into paise and the 1-based page into the backend's 0-based page", () => {
    expect(toApiParams({ ...none, q: "x", minPrice: 1299, maxPrice: 5000, minRating: 4, sort: "rating", page: 3 }, "hi")).toEqual({
      q: "x", category: [], brand: [], minPricePaise: 129900, maxPricePaise: 500000, minRating: 4,
      sort: "rating", lang: "hi", page: 2, size: 20,
    });
  });

  it("leaves prices out when they are not set (0 rupees is a real price)", () => {
    const p = toApiParams({ ...none, minPrice: 0 }, "en");
    expect(p.minPricePaise).toBe(0);
    expect(p.maxPricePaise).toBeUndefined();
  });
});

describe("toUrlParams", () => {
  it("writes only what is set, and leaves out the default sort and first page", () => {
    expect(toUrlParams(none)).toEqual({});
    expect(toUrlParams({ ...none, sort: "relevance" })).toEqual({});
    expect(
      toUrlParams({ q: "a", category: ["x"], brand: [2], minPrice: 0, maxPrice: 9, minRating: 3, sort: "newest", page: 2 }),
    ).toEqual({ q: "a", category: ["x"], brand: ["2"], minPrice: "0", maxPrice: "9", minRating: "3", sort: "newest", page: "2" });
  });

  it("applies overrides without changing the original", () => {
    const f = { ...none, q: "a", page: 4 };
    expect(toUrlParams(f, { page: 1 })).toEqual({ q: "a" });
    expect(f.page).toBe(4);
  });
});

describe("hasActiveFilters", () => {
  it("is true for any narrowing filter, but not for a keyword alone", () => {
    expect(hasActiveFilters({ ...none, q: "x" })).toBe(false);
    expect(hasActiveFilters({ ...none, category: ["a"] })).toBe(true);
    expect(hasActiveFilters({ ...none, brand: [1] })).toBe(true);
    expect(hasActiveFilters({ ...none, minPrice: 0 })).toBe(true);
    expect(hasActiveFilters({ ...none, maxPrice: 1 })).toBe(true);
    expect(hasActiveFilters({ ...none, minRating: 2 })).toBe(true);
  });
});

describe("isShowableImage", () => {
  it("accepts only https addresses on the configured image host", () => {
    expect(isShowableImage("https://placehold.co/600x600/png?text=A")).toBe(true);
    expect(isShowableImage("http://placehold.co/a.png")).toBe(false);
    expect(isShowableImage("https://evil.example/a.png")).toBe(false);
    expect(isShowableImage("javascript:alert(1)")).toBe(false);
    expect(isShowableImage("not a url")).toBe(false);
    expect(isShowableImage(null)).toBe(false);
    expect(isShowableImage("")).toBe(false);
  });
});

describe("searchProducts", () => {
  it("calls the products endpoint with the converted parameters and no caching", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ items: [] }), { status: 200 }));
    await searchProducts({ ...none, q: "kurta", minPrice: 10, page: 2 }, "en");
    const [url, init] = spy.mock.calls[0];
    const u = new URL(String(url), "http://x");
    expect(u.pathname).toBe("/api/v1/products");
    expect(u.searchParams.get("q")).toBe("kurta");
    expect(u.searchParams.get("minPricePaise")).toBe("1000");
    expect(u.searchParams.get("page")).toBe("1");
    expect(u.searchParams.get("lang")).toBe("en");
    expect(init?.cache).toBe("no-store");
  });
});
