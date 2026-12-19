import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { axe } from "@/test/axe";
import { renderWithIntl } from "@/test/render";
import type { ProductSummary, SearchFilters, SearchResponse } from "@/lib/catalogue";
import FilterPanel from "./FilterPanel";
import Pagination from "./Pagination";
import ProductCard from "./ProductCard";
import SearchResults from "./SearchResults";

vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en/search",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

export const product = (over: Partial<ProductSummary> = {}): ProductSummary => ({
  id: 1, title: "Kiraya Eco Kurta", brand: "Kiraya", categorySlug: "fashion",
  imageUrl: "https://placehold.co/600x600/png?text=Kurta", pricePaise: 129900, maxPricePaise: 129900,
  mrpPaise: 199900, discountPercent: 35, avgRating: 3.44, ratingCount: 111, inStock: true, returnable: true, ...over,
});

const facets: SearchResponse["facets"] = {
  categories: [{ slug: "fashion", name: "Fashion", count: 3 }, { slug: "books", name: "Books", count: 1 }],
  brands: [{ id: 7, name: "Kiraya", count: 2 }],
  priceRange: { minPaise: 100, maxPaise: 900 },
};

const response = (over: Partial<SearchResponse> = {}): SearchResponse => ({
  items: [product(), product({ id: 2, title: "Plain Shirt" })], page: 0, size: 20, totalItems: 2, totalPages: 1, facets, ...over,
});

const filters = (over: Partial<SearchFilters> = {}): SearchFilters => ({ category: [], brand: [], page: 1, ...over });

describe("ProductCard", () => {
  const card = (p: ProductSummary, locale: "en" | "hi" = "en") =>
    renderWithIntl(<ul><ProductCard product={p} /></ul>, locale);

  it("shows title, brand, price, M.R.P., discount and rating", () => {
    card(product());
    expect(screen.getByRole("heading", { level: 3, name: "Kiraya Eco Kurta" })).toBeInTheDocument();
    expect(screen.getByText("Kiraya")).toBeInTheDocument();
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
    expect(screen.getByText("₹1,999")).toBeInTheDocument();
    expect(screen.getByText("35% off")).toBeInTheDocument();
    expect(screen.getByText("Rated 3.4 out of 5, 111 ratings")).toBeInTheDocument();
    expect(screen.queryByText("Out of stock")).not.toBeInTheDocument();
  });

  it("links the title to the product's page in the current language, so the whole card opens it", () => {
    card(product({ id: 42 }));
    expect(screen.getByRole("link", { name: "Kiraya Eco Kurta" })).toHaveAttribute("href", "/en/products/42");
  });

  it("links to the Hindi page in Hindi", () => {
    card(product({ id: 42 }), "hi");
    expect(screen.getByRole("link", { name: "Kiraya Eco Kurta" })).toHaveAttribute("href", "/hi/products/42");
  });

  it("shows paise exactly and no discount when the price equals the M.R.P.", () => {
    card(product({ pricePaise: 12950, mrpPaise: 12950, discountPercent: 0 }));
    expect(screen.getByText("₹129.50")).toBeInTheDocument();
    expect(screen.queryByText(/% off/)).not.toBeInTheDocument();
  });

  it("does not show a discount when the percentage is above zero but the M.R.P. is not higher", () => {
    card(product({ pricePaise: 5000, mrpPaise: 5000, discountPercent: 10 }));
    expect(screen.queryByText(/% off/)).not.toBeInTheDocument();
  });

  it("marks an out-of-stock product", () => {
    card(product({ inStock: false }));
    expect(screen.getByText("Out of stock")).toBeInTheDocument();
  });

  it("says so when there are no ratings", () => {
    card(product({ ratingCount: 0, avgRating: 0 }));
    expect(screen.getByText("No ratings yet")).toBeInTheDocument();
  });

  it("uses a text placeholder when there is no usable image", () => {
    const { container } = card(product({ imageUrl: "https://evil.example/x.png" }));
    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByText("No image")).toBeInTheDocument();
  });

  it("shows the image from the allowed host without alt text clutter", () => {
    const { container } = card(product());
    const img = container.querySelector("img");
    expect(img).not.toBeNull();
    expect(img).toHaveAttribute("alt", "");
  });

  it("writes rupees and text in Hindi", () => {
    card(product(), "hi");
    expect(screen.getByText("35% की छूट")).toBeInTheDocument();
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
  });

  it("shows markup in a title as plain text", () => {
    const { container } = card(product({ title: '<img src=x onerror="alert(1)">', brand: "<b>x</b>" }));
    expect(screen.getByText('<img src=x onerror="alert(1)">')).toBeInTheDocument();
    expect(container.querySelector("b")).toBeNull();
    expect(container.querySelectorAll("img").length).toBeLessThanOrEqual(1); // only the product picture
  });
});

describe("FilterPanel", () => {
  it("is a GET form to the search page with a labelled control for every filter", () => {
    renderWithIntl(<FilterPanel filters={filters({ q: "shirt" })} facets={facets} />);
    const form = screen.getByRole("form", { name: "Filters" });
    expect(form).toHaveAttribute("method", "get");
    expect(form).toHaveAttribute("action", "/en/search");
    expect(form.querySelector('input[name="q"]')).toHaveValue("shirt");
    expect(screen.getByRole("group", { name: "Category" })).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: "Fashion (3)" })).not.toBeChecked();
    expect(screen.getByRole("group", { name: "Brand" })).toBeInTheDocument();
    expect(screen.getByLabelText("Minimum price")).toHaveAttribute("type", "number");
    expect(screen.getByLabelText("Customer rating")).toBeInTheDocument();
    expect(screen.getByLabelText("Sort by")).toHaveValue("relevance");
    expect(screen.getByRole("button", { name: "Apply" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Clear filters" })).not.toBeInTheDocument();
  });

  it("shows the current choices and offers to clear them, keeping the keyword", () => {
    renderWithIntl(
      <FilterPanel filters={filters({ q: "shirt", category: ["books"], brand: [7], minPrice: 100, maxPrice: 900, minRating: 4, sort: "price_desc" })} facets={facets} />,
    );
    expect(screen.getByRole("checkbox", { name: "Books (1)" })).toBeChecked();
    expect(screen.getByRole("checkbox", { name: "Kiraya (2)" })).toBeChecked();
    expect(screen.getByLabelText("Minimum price")).toHaveValue(100);
    expect(screen.getByLabelText("Maximum price")).toHaveValue(900);
    expect(screen.getByLabelText("Customer rating")).toHaveValue("4");
    expect(screen.getByLabelText("Sort by")).toHaveValue("price_desc");
    expect(screen.getByRole("link", { name: "Clear filters" })).toHaveAttribute("href", "/en/search?q=shirt");
  });

  it("offers to clear when only a sort is chosen, and without a keyword the link has no query", () => {
    renderWithIntl(<FilterPanel filters={filters({ sort: "newest" })} facets={facets} />);
    expect(screen.getByRole("link", { name: "Clear filters" })).toHaveAttribute("href", "/en/search");
  });

  it("leaves out the category and brand groups when there are no facets", () => {
    renderWithIntl(<FilterPanel filters={filters()} facets={{ categories: [], brands: [], priceRange: { minPaise: null, maxPaise: null } }} />);
    expect(screen.queryByRole("group", { name: "Category" })).not.toBeInTheDocument();
    expect(screen.queryByRole("group", { name: "Brand" })).not.toBeInTheDocument();
    expect(screen.getByRole("group", { name: /Price/ })).toBeInTheDocument();
  });

  it("works with no facets at all", () => {
    renderWithIntl(<FilterPanel filters={filters()} />);
    expect(screen.queryByRole("group", { name: "Category" })).not.toBeInTheDocument();
  });

  it("is in Hindi and has no accessibility violations", async () => {
    const { container } = renderWithIntl(<FilterPanel filters={filters()} facets={facets} />, "hi");
    expect(screen.getByRole("form", { name: "फ़िल्टर" })).toHaveAttribute("action", "/hi/search");
    expect(await axe(container)).toHaveNoViolations();
  });
});

describe("Pagination", () => {
  it("shows nothing for a single page", () => {
    const { container } = renderWithIntl(<Pagination filters={filters()} totalPages={1} />);
    expect(container).toBeEmptyDOMElement();
  });

  it("links to the next page only on the first page, keeping the filters", () => {
    renderWithIntl(<Pagination filters={filters({ q: "a", category: ["x"] })} totalPages={3} />);
    const nav = screen.getByRole("navigation", { name: "Pages" });
    expect(within(nav).getByText("Page 1 of 3")).toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Previous" })).not.toBeInTheDocument();
    const href = within(nav).getByRole("link", { name: "Next" }).getAttribute("href")!;
    const u = new URL(href, "http://x");
    expect(u.pathname).toBe("/en/search");
    expect(u.searchParams.get("page")).toBe("2");
    expect(u.searchParams.get("q")).toBe("a");
    expect(u.searchParams.getAll("category")).toEqual(["x"]);
  });

  it("links both ways in the middle and goes back to a link without page for page 1", () => {
    renderWithIntl(<Pagination filters={filters({ page: 2 })} totalPages={3} />);
    expect(screen.getByRole("link", { name: "Previous" })).toHaveAttribute("href", "/en/search");
    expect(screen.getByRole("link", { name: "Next" })).toHaveAttribute("href", "/en/search?page=3");
  });

  it("has no next link on the last page, and is in Hindi", () => {
    renderWithIntl(<Pagination filters={filters({ page: 3 })} totalPages={3} />, "hi");
    expect(screen.getByText("पेज 3 / 3")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "अगला" })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "पिछला" })).toBeInTheDocument();
  });
});

describe("SearchResults", () => {
  it("lists the products with a count, filters and one h1", async () => {
    const { container } = renderWithIntl(<SearchResults filters={filters({ q: "kurta" })} data={response()} />);
    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
    expect(screen.getByText("You searched for: kurta")).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("2 products found");
    expect(screen.getAllByRole("listitem")).toHaveLength(2);
    expect(screen.getByRole("form", { name: "Filters" })).toBeInTheDocument();
    expect(await axe(container)).toHaveNoViolations();
  });

  it("uses the singular for one product", () => {
    renderWithIntl(<SearchResults filters={filters()} data={response({ items: [product()], totalItems: 1 })} />);
    expect(screen.getByRole("status")).toHaveTextContent("1 product found");
  });

  it("shows the empty state, still with the filters so they can be changed", async () => {
    const { container } = renderWithIntl(
      <SearchResults filters={filters({ q: "zzz" })} data={response({ items: [], totalItems: 0, totalPages: 0 })} />,
    );
    expect(screen.getByRole("heading", { name: "No products found" })).toBeInTheDocument();
    expect(screen.getByText(/remove some filters/)).toBeInTheDocument();
    expect(screen.queryByRole("list")).not.toBeInTheDocument();
    expect(screen.getByRole("form", { name: "Filters" })).toBeInTheDocument();
    expect(await axe(container)).toHaveNoViolations();
  });

  it("shows the empty state in Hindi", () => {
    renderWithIntl(<SearchResults filters={filters()} data={response({ items: [], totalItems: 0, totalPages: 0 })} />, "hi");
    expect(screen.getByRole("heading", { name: "कोई उत्पाद नहीं मिला" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("0 उत्पाद मिला");
  });

  it("shows a plain-language error and a way to retry when the backend failed", async () => {
    const { container } = renderWithIntl(<SearchResults filters={filters({ q: "kurta", page: 2 })} />);
    const alert = screen.getByRole("alert");
    expect(within(alert).getByRole("heading", { name: "We could not load the products" })).toBeInTheDocument();
    expect(alert).toHaveTextContent("not responding");
    expect(alert).not.toHaveTextContent(/exception|stack|fetch|500|ECONN/i);
    expect(within(alert).getByRole("link", { name: "Try again" })).toHaveAttribute("href", "/en/search?q=kurta&page=2");
    expect(screen.queryByRole("form")).not.toBeInTheDocument();
    expect(await axe(container)).toHaveNoViolations();
  });

  it("shows the error in Hindi", () => {
    renderWithIntl(<SearchResults filters={filters()} />, "hi");
    expect(screen.getByRole("heading", { name: "हम उत्पाद लोड नहीं कर सके" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "फिर कोशिश करें" })).toHaveAttribute("href", "/hi/search");
  });

  it("explains a page number beyond the last page and links to page 1", () => {
    renderWithIntl(<SearchResults filters={filters({ q: "a", page: 9 })} data={response({ items: [], totalItems: 5, totalPages: 1 })} />);
    expect(screen.getByText("There is no such page of results.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Go to the first page" })).toHaveAttribute("href", "/en/search?q=a");
  });

  it("shows paging when there are several pages", () => {
    renderWithIntl(<SearchResults filters={filters()} data={response({ totalItems: 45, totalPages: 3 })} />);
    expect(screen.getByRole("navigation", { name: "Pages" })).toBeInTheDocument();
  });

  it("renders in Hindi with rupee amounts", async () => {
    const { container } = renderWithIntl(<SearchResults filters={filters({ q: "कुर्ता" })} data={response()} />, "hi");
    expect(screen.getByText("आपने खोजा: कुर्ता")).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("2 उत्पाद मिले");
    expect(screen.getAllByText("₹1,299")).toHaveLength(2);
    expect(await axe(container)).toHaveNoViolations();
  });
});
