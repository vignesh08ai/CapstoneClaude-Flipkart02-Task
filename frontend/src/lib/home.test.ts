import { afterEach, describe, expect, it, vi } from "vitest";
import { CATEGORY_SLUGS, HOME_REVALIDATE_SECONDS, SECTION_SIZE, loadHome, pickDeals } from "./home";
import { productSummary } from "@/test/fixtures";

const answer = (items: unknown[]) =>
  new Response(JSON.stringify({ items, page: 0, size: 50, totalItems: items.length, totalPages: 1, facets: {} }), { status: 200 });

afterEach(() => vi.restoreAllMocks());

describe("pickDeals", () => {
  it("puts the highest percentage off first, keeps the incoming order for equal discounts, and skips full-price and sold-out products", () => {
    const products = [
      productSummary({ id: 1, discountPercent: 20 }),
      productSummary({ id: 2, discountPercent: 50 }),
      productSummary({ id: 3, discountPercent: 0, mrpPaise: 129900 }),
      productSummary({ id: 4, discountPercent: 50, inStock: false }),
      productSummary({ id: 5, discountPercent: 50 }),
      productSummary({ id: 6, discountPercent: 35, mrpPaise: 129900, pricePaise: 129900 }),
    ];
    expect(pickDeals(products).map((p) => p.id)).toEqual([2, 5, 1]);
  });

  it("returns at most the limit", () => {
    const many = Array.from({ length: 30 }, (_, i) => productSummary({ id: i + 1, discountPercent: 10 + (i % 5) }));
    expect(pickDeals(many)).toHaveLength(SECTION_SIZE);
    expect(pickDeals(many, 3)).toHaveLength(3);
  });
});

describe("the categories", () => {
  it("are the seven of the catalogue", () => {
    expect(CATEGORY_SLUGS).toEqual(["fashion", "electronics", "mobiles", "home-furniture", "books", "beauty-personal-care", "grocery-perishables"]);
  });
});

describe("loadHome", () => {
  it("asks the existing search API for in-stock products, best rated and newest, and asks Next.js to keep the answers for 5 minutes", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async () => answer([productSummary()]));
    await loadHome("hi");
    const urls = spy.mock.calls.map((c) => new URL(String(c[0]), "http://x"));
    expect(urls.map((u) => u.searchParams.get("sort")).sort()).toEqual(["newest", "rating"]);
    for (const u of urls) {
      expect(u.pathname).toBe("/api/v1/products");
      expect(u.searchParams.get("inStock")).toBe("true");
      expect(u.searchParams.get("lang")).toBe("hi");
    }
    for (const call of spy.mock.calls) {
      expect((call[1] as { next?: { revalidate: number } }).next).toEqual({ revalidate: HOME_REVALIDATE_SECONDS });
    }
  });

  it("never trusts a reused EMPTY answer: it asks again live, so a catalogue that was still loading shows up at once", async () => {
    let calls = 0;
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async (_input, init) => {
      calls++;
      // the reused (cached) answer is empty; a live ask finds the products
      return (init as { cache?: string }).cache === "no-store" ? answer([productSummary({ id: 5 })]) : answer([]);
    });
    const home = await loadHome("en");
    expect(home.topRated.map((p) => p.id)).toEqual([5]);
    expect(home.newest.map((p) => p.id)).toEqual([5]);
    expect(calls).toBe(4); // two lists, each asked once reused and once live
    expect(spy.mock.calls.filter((c) => (c[1] as { cache?: string }).cache === "no-store")).toHaveLength(2);
  });

  it("does not ask twice when the reused answer has products", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async () => answer([productSummary()]));
    await loadHome("en");
    expect(spy).toHaveBeenCalledTimes(2);
  });

  it("is simply empty, not unavailable, when the shop really has no products", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => answer([]));
    expect(await loadHome("en")).toEqual({ topRated: [], deals: [], newest: [], unavailable: false });
  });

  it("builds the three sections from the two answers", async () => {
    const best = Array.from({ length: 12 }, (_, i) => productSummary({ id: i + 1, discountPercent: i + 1 }));
    const fresh = [productSummary({ id: 99 })];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      new URL(String(input), "http://x").searchParams.get("sort") === "rating" ? answer(best) : answer(fresh),
    );
    const home = await loadHome("en");
    expect(home.unavailable).toBe(false);
    expect(home.topRated.map((p) => p.id)).toEqual([1, 2, 3, 4, 5, 6, 7, 8]);
    expect(home.deals.map((p) => p.id)).toEqual([12, 11, 10, 9, 8, 7, 6, 5]);
    expect(home.newest.map((p) => p.id)).toEqual([99]);
  });

  it("still shows what loaded when one list fails", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      new URL(String(input), "http://x").searchParams.get("sort") === "rating"
        ? new Response(JSON.stringify({ code: "INTERNAL_ERROR", message: "x" }), { status: 500 })
        : answer([productSummary({ id: 7 })]),
    );
    const home = await loadHome("en");
    expect(home.unavailable).toBe(false);
    expect(home.topRated).toEqual([]);
    expect(home.newest.map((p) => p.id)).toEqual([7]);
  });

  it("is unavailable, not an exception, when the shop cannot be reached", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("fetch failed"));
    expect(await loadHome("en")).toEqual({ topRated: [], deals: [], newest: [], unavailable: true });
  });

  it("is unavailable when the shop answers with errors", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("<html>bad gateway</html>", { status: 502 }));
    expect((await loadHome("en")).unavailable).toBe(true);
  });

  it("does not hide a programming error", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("not json", { status: 200 }));
    await expect(loadHome("en")).rejects.toThrow();
  });
});
