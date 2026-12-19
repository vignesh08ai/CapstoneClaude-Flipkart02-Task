import { act, screen } from "@testing-library/react";
import { Suspense } from "react";
import { axe } from "@/test/axe";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AppLocale } from "@/i18n/routing";
import { productDetail } from "@/test/fixtures";
import { renderWithIntl } from "@/test/render";
import CatchAll from "./[locale]/[...rest]/page";
import NotFound from "./[locale]/not-found";
import HomePage from "./[locale]/page";
import CartPage, { generateMetadata as cartMetadata } from "./[locale]/cart/page";
import ProductPage, { generateMetadata as productMetadata } from "./[locale]/products/[id]/page";
import SearchPage from "./[locale]/search/page";
import type { RawParams } from "@/lib/catalogue";

const setRequestLocale = vi.hoisted(() => vi.fn());
const connection = vi.hoisted(() => vi.fn(async () => undefined));
// `connection()` only works inside a real Next.js request; here it is a stand-in that records the call.
vi.mock("next/server", () => ({ connection }));
vi.mock("next-intl/server", async () => {
  const { messages } = await import("@/test/render");
  return {
    setRequestLocale,
    // Reads the real message files, so the tab titles tested below are the ones visitors see.
    getTranslations: async ({ locale, namespace }: { locale: "en" | "hi"; namespace: "Cart" }) =>
      (key: string) => (messages[locale][namespace] as Record<string, string>)[key],
  };
});
vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

// Pages are checked in English and Hindi (NFR-7), and for accessibility (NFR-5).
beforeEach(() => {
  setRequestLocale.mockClear();
  connection.mockClear();
});

// The pages read their parameters with React's use(), which waits for a promise. That needs a Suspense
// boundary, and React requires act() to be awaited when something suspends inside it.
async function renderPage(ui: React.ReactElement, locale: AppLocale = "en") {
  let result!: ReturnType<typeof renderWithIntl>;
  await act(async () => {
    result = renderWithIntl(<Suspense fallback={<p>loading</p>}>{ui}</Suspense>, locale);
  });
  return result;
}

const params = (locale: string) => Promise.resolve({ locale });

describe("home page", () => {
  afterEach(() => vi.restoreAllMocks());
  const answer = (items: unknown[]) => new Response(JSON.stringify({ items, page: 0, size: 50, totalItems: items.length, totalPages: 1, facets: {} }), { status: 200 });
  const product = (id: number, title: string, discountPercent = 35) => ({
    id, title, brand: "Kiraya", categorySlug: "fashion", imageUrl: "https://placehold.co/600x600/png?text=K", pricePaise: 129900,
    maxPricePaise: 129900, mrpPaise: 199900, discountPercent, avgRating: 4.2, ratingCount: 10, inStock: true, returnable: true,
  });
  /** The page is an async server component: call it, then render what it returns. */
  async function renderHome(locale: AppLocale = "en") {
    const page = await HomePage({ params: params(locale) });
    return renderWithIntl(page, locale);
  }

  it.each([
    ["en", "Welcome to Storefront", "Top Kurta"],
    ["hi", "Storefront में आपका स्वागत है", "हिन्दी कुर्ता"],
  ] as const)("shows its heading and real products in %s and tells Next which language to render", async (locale, heading, title) => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => answer([product(1, title)]));
    await renderHome(locale);

    expect(await screen.findByRole("heading", { level: 1, name: heading })).toBeInTheDocument();
    expect(screen.getAllByRole("link", { name: title }).length).toBeGreaterThan(0);
    expect(setRequestLocale).toHaveBeenCalledWith(locale);
    expect(connection).toHaveBeenCalled();
  });

  it("still renders, with the categories and a plain message, when the backend is down (the build and the page never need it)", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("fetch failed"));
    await renderHome();
    expect(screen.getByRole("heading", { level: 1 })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Fashion" })).toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent("We could not load products right now");
  });

  it("has exactly one h1 and no accessibility violations", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => answer([product(1, "Top Kurta"), product(2, "Second Kurta", 10)]));
    const { container } = await renderHome();
    await screen.findByRole("heading", { level: 1 });

    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
    expect(await axe(container)).toHaveNoViolations();
  });
});

describe("search page", () => {
  const backend = (body: unknown, status = 200) =>
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify(body), { status }));
  const result = (over: Record<string, unknown> = {}) => ({
    items: [
      { id: 1, title: "Kiraya Eco Kurta", brand: "Kiraya", categorySlug: "fashion", imageUrl: "https://placehold.co/600x600/png?text=K",
        pricePaise: 129900, maxPricePaise: 129900, mrpPaise: 199900, discountPercent: 35, avgRating: 3.4, ratingCount: 111, inStock: true, returnable: true },
    ],
    page: 0, size: 20, totalItems: 1, totalPages: 1,
    facets: { categories: [], brands: [], priceRange: { minPaise: null, maxPaise: null } }, ...over,
  });
  /** The page is an async server component: call it, then render what it returns. */
  async function renderSearch(raw: RawParams, locale: AppLocale = "en") {
    const ui = await SearchPage({ params: params(locale), searchParams: Promise.resolve(raw) });
    return renderWithIntl(ui, locale);
  }
  const sent = (spy: ReturnType<typeof backend>) => new URL(String(spy.mock.calls[0][0]), "http://x");

  afterEach(() => vi.restoreAllMocks());

  it("fetches products from the backend and shows them", async () => {
    const spy = backend(result());
    await renderSearch({ q: "kurta" });

    expect(screen.getByRole("heading", { level: 1, name: "Search results" })).toBeInTheDocument();
    expect(screen.getByText("Kiraya Eco Kurta")).toBeInTheDocument();
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
    expect(sent(spy).pathname).toBe("/api/v1/products");
    expect(sent(spy).searchParams.get("q")).toBe("kurta");
    expect(setRequestLocale).toHaveBeenCalledWith("en");
  });

  it("asks for Hindi content and shows the keyword in Hindi", async () => {
    const spy = backend(result());
    await renderSearch({ q: "कुर्ता" }, "hi");

    expect(sent(spy).searchParams.get("lang")).toBe("hi");
    expect(screen.getByText("आपने खोजा: कुर्ता")).toBeInTheDocument();
  });

  it("passes filters, sort and page on in the backend's units", async () => {
    const spy = backend(result());
    await renderSearch({ category: ["fashion"], brand: "3", minPrice: "100", maxPrice: "2000", minRating: "4", sort: "price_asc", page: "2" });

    const p = sent(spy).searchParams;
    expect(p.getAll("category")).toEqual(["fashion"]);
    expect(p.get("brand")).toBe("3");
    expect(p.get("minPricePaise")).toBe("10000");
    expect(p.get("maxPricePaise")).toBe("200000");
    expect(p.get("minRating")).toBe("4");
    expect(p.get("sort")).toBe("price_asc");
    expect(p.get("page")).toBe("1");
  });

  it("shows the empty state when nothing matches", async () => {
    backend(result({ items: [], totalItems: 0, totalPages: 0 }));
    await renderSearch({ q: "zzz" });
    expect(screen.getByRole("heading", { name: "No products found" })).toBeInTheDocument();
  });

  it.each([
    ["the server cannot be reached", () => vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("fetch failed"))],
    ["the backend answers with an error", () => backend({ code: "INTERNAL_ERROR", message: "Something went wrong" }, 500)],
  ])("shows a plain-language error when %s", async (_name, arrange) => {
    arrange();
    await renderSearch({ q: "kurta" });
    expect(screen.getByRole("alert")).toHaveTextContent("We could not load the products");
    expect(screen.queryByText(/TypeError|fetch failed|INTERNAL_ERROR/)).not.toBeInTheDocument();
  });

  it("does not hide a programming error as a 'try again' message", async () => {
    // A 200 answer that is not JSON is not a network problem; it must not be shown as "the shop is not responding".
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("not json", { status: 200 }));
    await expect(renderSearch({})).rejects.toThrow(SyntaxError);
  });

  it("shows markup typed into the search box as plain text, never as HTML", async () => {
    backend(result({ items: [], totalItems: 0, totalPages: 0 }));
    const attack = '<img src=x onerror="alert(1)"><script>alert(2)</script>';
    const { container } = await renderSearch({ q: attack });

    expect(screen.getByText(`You searched for: ${attack}`)).toBeInTheDocument();
    expect(container.querySelector("script")).toBeNull();
    expect(container.querySelector("img")).toBeNull();
  });

  it("uses only the first keyword when repeated, trims spaces, and cuts it to 100 characters", async () => {
    backend(result());
    await renderSearch({ q: ["  shirt  ", "ignored"] });
    expect(screen.getByText("You searched for: shirt")).toBeInTheDocument();
  });

  it("cuts an overlong keyword to the backend's 100-character limit", async () => {
    const spy = backend(result());
    await renderSearch({ q: "a".repeat(250) });
    expect(sent(spy).searchParams.get("q")).toBe("a".repeat(100));
  });

  it("treats a blank keyword as no keyword", async () => {
    const spy = backend(result());
    await renderSearch({ q: "   " });
    expect(screen.queryByText(/You searched for/)).not.toBeInTheDocument();
    expect(sent(spy).searchParams.has("q")).toBe(false);
  });

  it("has no accessibility violations with results", async () => {
    backend(result());
    const { container } = await renderSearch({ q: "kurta" });
    expect(await axe(container)).toHaveNoViolations();
  });
});

describe("product detail page", () => {
  const backend = (body: unknown, status = 200) =>
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify(body), { status }));
  async function renderProduct(id: string, raw: RawParams = {}, locale: AppLocale = "en") {
    const ui = await ProductPage({ params: Promise.resolve({ locale, id }), searchParams: Promise.resolve(raw) });
    return renderWithIntl(ui, locale);
  }
  const sent = (spy: ReturnType<typeof backend>) => new URL(String(spy.mock.calls[0][0]), "http://x");
  const is404 = expect.objectContaining({ digest: expect.stringContaining("404") });

  afterEach(() => vi.restoreAllMocks());

  it("fetches the product from the backend and shows it", async () => {
    const spy = backend(productDetail());
    await renderProduct("1");

    expect(screen.getByRole("heading", { level: 1, name: "Kiraya Eco Kurta" })).toBeInTheDocument();
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
    expect(sent(spy).pathname).toBe("/api/v1/products/1");
    expect(sent(spy).searchParams.get("lang")).toBe("en");
    expect(setRequestLocale).toHaveBeenCalledWith("en");
  });

  it("shows the variant named in the address", async () => {
    backend(productDetail());
    await renderProduct("1", { variant: "12" });
    expect(screen.getByText("₹1,499.50")).toBeInTheDocument();
    expect(screen.getByText("Only a few left")).toBeInTheDocument();
  });

  it("shows a sold-out variant as unavailable", async () => {
    backend(productDetail());
    await renderProduct("1", { variant: "13" });
    expect(screen.getByRole("button", { name: "Add to cart" })).toBeDisabled();
    expect(screen.getAllByText(/Out of stock/).length).toBeGreaterThan(0);
  });

  it("ignores a bad variant in the address and shows the default one", async () => {
    backend(productDetail());
    await renderProduct("1", { variant: "abc" });
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
  });

  it("asks for Hindi content and shows Hindi interface text", async () => {
    const spy = backend(productDetail({ title: "कीराया इको कुर्ता" }));
    await renderProduct("1", {}, "hi");
    expect(sent(spy).searchParams.get("lang")).toBe("hi");
    expect(screen.getByRole("heading", { level: 1, name: "कीराया इको कुर्ता" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "कार्ट में जोड़ें" })).toBeEnabled();
  });

  it("shows the not-found page when the backend says the product does not exist", async () => {
    backend({ code: "PRODUCT_NOT_FOUND", message: "Product not found" }, 404);
    await expect(renderProduct("999")).rejects.toEqual(is404);
  });

  it.each([["abc"], ["-1"], ["0"], ["1.5"], ["99999999999999999999"], ["1e3"], ["%20"]])(
    "treats %j as not found without asking the backend",
    async (id) => {
      const spy = backend(productDetail());
      await expect(renderProduct(id)).rejects.toEqual(is404);
      expect(spy).not.toHaveBeenCalled();
    },
  );

  it("rejects an unsupported language", async () => {
    backend(productDetail());
    await expect(renderProduct("1", {}, "fr" as AppLocale)).rejects.toEqual(is404);
  });

  it.each([
    ["the server cannot be reached", () => vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("fetch failed"))],
    ["the backend answers with an error", () => backend({ code: "INTERNAL_ERROR", message: "Something went wrong" }, 500)],
    ["the backend refuses the request", () => backend({ code: "VALIDATION_FAILED", message: "bad" }, 400)],
  ])("shows a plain-language error when %s", async (_name, arrange) => {
    arrange();
    await renderProduct("1", { variant: "12" });
    expect(screen.getByRole("alert")).toHaveTextContent("We could not load this product");
    expect(screen.queryByText(/TypeError|fetch failed|INTERNAL_ERROR/)).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Try again" })).toHaveAttribute("href", "/en/products/1?variant=12");
  });

  it("does not hide a programming error as a 'try again' message", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("not json", { status: 200 }));
    await expect(renderProduct("1")).rejects.toThrow(SyntaxError);
  });

  it("has no accessibility violations", async () => {
    backend(productDetail());
    const { container } = await renderProduct("1");
    expect(await axe(container)).toHaveNoViolations();
  });
});

describe("tab titles", () => {
  afterEach(() => vi.restoreAllMocks());

  it.each([
    ["en", "Your cart"],
    ["hi", "आपका कार्ट"],
  ] as const)("the cart page is titled in %s", async (locale, title) => {
    expect(await cartMetadata({ params: params(locale) })).toEqual({ title });
  });

  it("the cart page still renders its content", async () => {
    const ui = await CartPage({ params: params("en") });
    expect(ui).toBeTruthy();
  });

  it.each([
    ["en", "Kiraya Eco Kurta"],
    ["hi", "किराया इको कुर्ता"],
  ] as const)("the product page is titled with the product's name in %s", async (locale, title) => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValue(new Response(JSON.stringify(productDetail({ title })), { status: 200 }));
    expect(await productMetadata({ params: Promise.resolve({ locale, id: "1" }) })).toEqual({ title });
    expect(new URL(String(spy.mock.calls[0][0]), "http://x").searchParams.get("lang")).toBe(locale);
  });

  it("passes a product name through as plain text (the page escapes it when it writes the title)", async () => {
    const name = "<script>alert(1)</script> & Co";
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify(productDetail({ title: name })), { status: 200 }),
    );
    expect(await productMetadata({ params: Promise.resolve({ locale: "en", id: "1" }) })).toEqual({ title: name });
  });

  it("has no title of its own, and does not ask the backend, for an id that cannot exist", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    expect(await productMetadata({ params: Promise.resolve({ locale: "en", id: "abc" }) })).toEqual({});
    expect(spy).not.toHaveBeenCalled();
  });

  it("has no title of its own when the backend fails or does not know the product", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ code: "PRODUCT_NOT_FOUND", message: "x" }), { status: 404 }));
    expect(await productMetadata({ params: Promise.resolve({ locale: "en", id: "5" }) })).toEqual({});
    vi.restoreAllMocks();
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    expect(await productMetadata({ params: Promise.resolve({ locale: "en", id: "5" }) })).toEqual({});
  });
});

describe("not-found page", () => {
  it.each([
    ["en", "Page not found", "Go back to the home page"],
    ["hi", "पेज नहीं मिला", "होम पेज पर वापस जाएँ"],
  ] as const)("is written in %s and links home", (locale, title, linkText) => {
    renderWithIntl(<NotFound />, locale);

    expect(screen.getByRole("heading", { level: 1, name: title })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: linkText })).toHaveAttribute("href", `/${locale}`);
  });

  it("has no accessibility violations", async () => {
    const { container } = renderWithIntl(<NotFound />, "en");
    expect(await axe(container)).toHaveNoViolations();
  });
});

describe("unknown path under a language", () => {
  it("is turned into the not-found page", () => {
    expect(() => CatchAll()).toThrow(expect.objectContaining({ digest: expect.stringContaining("404") }));
  });
});
