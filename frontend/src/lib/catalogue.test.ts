import { afterEach, describe, expect, it, vi } from "vitest";
import {
  getProduct,
  hasActiveFilters,
  imagesForVariant,
  isShowableImage,
  parseFilters,
  parseId,
  pickVariant,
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

describe("parseId", () => {
  it.each([["1", 1], ["42", 42], [" 7 ", 7], ["999999999999999", 999999999999999]])("accepts %j", (raw, n) => {
    expect(parseId(raw)).toBe(n);
  });

  it.each([["abc"], ["-1"], ["0"], ["00"], ["1.5"], ["1e3"], [""], ["   "], ["1000000000000000"], ["9223372036854775808"], ["12abc"], ["+5"]])(
    "rejects %j",
    (raw) => {
      expect(parseId(raw)).toBeUndefined();
    },
  );

  it("takes the first of a repeated parameter and ignores a missing one", () => {
    expect(parseId(["5", "6"])).toBe(5);
    expect(parseId(undefined)).toBeUndefined();
    expect(parseId([])).toBeUndefined();
  });
});

describe("pickVariant", () => {
  const v = (id: number, inStock: boolean) => ({ id, inStock }) as Parameters<typeof pickVariant>[0][number];

  it("uses the requested variant, even when it is sold out", () => {
    expect(pickVariant([v(1, true), v(2, false)], 2)?.id).toBe(2);
  });

  it("otherwise the first one in stock, otherwise the first", () => {
    expect(pickVariant([v(1, false), v(2, true), v(3, true)])?.id).toBe(2);
    expect(pickVariant([v(1, false), v(2, false)], 99)?.id).toBe(1);
  });

  it("gives nothing when there are no variants", () => {
    expect(pickVariant([])).toBeUndefined();
  });
});

describe("getProduct", () => {
  it("calls the product endpoint with the language and no caching", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ id: 5 }), { status: 200 }));
    await expect(getProduct(5, "hi")).resolves.toEqual({ id: 5 });
    const [url, init] = spy.mock.calls[0];
    const u = new URL(String(url), "http://x");
    expect(u.pathname).toBe("/api/v1/products/5");
    expect(u.searchParams.get("lang")).toBe("hi");
    expect(init?.cache).toBe("no-store");
  });
});

describe("imagesForVariant (FR-1.5)", () => {
  const shared = { url: "https://placehold.co/s", alt: "s", variantId: null };
  const legacy = { url: "https://placehold.co/l", alt: "l" }; // an API that does not send variantId
  const blue = { url: "https://placehold.co/b", alt: "b", variantId: 11 };
  const red = { url: "https://placehold.co/r", alt: "r", variantId: 12 };
  const all = [shared, blue, red, legacy];

  it("gives the variant's own pictures only", () => {
    expect(imagesForVariant(all, 11)).toEqual([blue]);
  });

  it("gives the shared pictures when the variant has none, when it is unknown, or when there is no variant", () => {
    expect(imagesForVariant(all, 99)).toEqual([shared, legacy]);
    expect(imagesForVariant(all, undefined)).toEqual([shared, legacy]);
  });

  it("gives nothing when there is nothing to show", () => {
    expect(imagesForVariant([], 11)).toEqual([]);
    expect(imagesForVariant([red], 11)).toEqual([]);
  });
});
