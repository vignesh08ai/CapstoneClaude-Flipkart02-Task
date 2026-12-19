import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { axe } from "@/test/axe";
import { productSummary } from "@/test/fixtures";
import { renderWithIntl } from "@/test/render";
import HomeSections from "./HomeSections";

vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

const sections = (over = {}) => ({
  topRated: [productSummary({ id: 1, title: "Top Kurta" }), productSummary({ id: 2, title: "Top Novel", discountPercent: 0, mrpPaise: 29900, pricePaise: 29900 })],
  deals: [productSummary({ id: 3, title: "Deal Watch", discountPercent: 60 })],
  newest: [productSummary({ id: 4, title: "Fresh Phone", inStock: true })],
  unavailable: false,
  ...over,
});

describe("HomeSections", () => {
  it("has one h1, links to the seven categories, and three product sections of product cards", () => {
    renderWithIntl(<HomeSections sections={sections()} />);
    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
    const nav = screen.getByRole("navigation", { name: "Shop by category" });
    const links = within(nav).getAllByRole("link");
    expect(links.map((l) => l.textContent)).toEqual(["Fashion", "Electronics", "Mobiles", "Home & Furniture", "Books", "Beauty & Personal Care", "Grocery & Perishables"]);
    expect(links[0]).toHaveAttribute("href", "/en/search?category=fashion");
    expect(links[6]).toHaveAttribute("href", "/en/search?category=grocery-perishables");

    const top = screen.getByRole("region", { name: "Top rated" });
    expect(within(top).getByRole("link", { name: "Top Kurta" })).toHaveAttribute("href", "/en/products/1");
    expect(within(top).getAllByRole("listitem")).toHaveLength(2);
    expect(within(top).getByRole("link", { name: "See all top rated" })).toHaveAttribute("href", "/en/search?sort=rating");
    const deals = screen.getByRole("region", { name: "Biggest deals" });
    expect(within(deals).getByText("60% off")).toBeInTheDocument();
    expect(within(deals).getByText("The products with the highest discount among the best rated.")).toBeInTheDocument();
    const fresh = screen.getByRole("region", { name: "New arrivals" });
    expect(within(fresh).getByRole("link", { name: "See all new arrivals" })).toHaveAttribute("href", "/en/search?sort=newest");
    expect(screen.getByRole("link", { name: "See all products" })).toHaveAttribute("href", "/en/search");
  });

  it("shows the prices through the same card as the search results", () => {
    renderWithIntl(<HomeSections sections={sections()} />);
    expect(screen.getAllByText("₹1,299").length).toBeGreaterThan(0);
    expect(screen.getAllByText("₹1,999", { selector: "s" }).length).toBeGreaterThan(0);
  });

  it("leaves out a section that has no products", () => {
    renderWithIntl(<HomeSections sections={sections({ deals: [] })} />);
    expect(screen.queryByRole("region", { name: "Biggest deals" })).not.toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Top rated" })).toBeInTheDocument();
  });

  it("keeps the categories and shows a plain message with a retry link when the shop cannot be reached", () => {
    renderWithIntl(<HomeSections sections={{ topRated: [], deals: [], newest: [], unavailable: true }} />);
    expect(screen.getByRole("heading", { level: 1 })).toBeInTheDocument();
    expect(screen.getAllByRole("link", { name: /Fashion|Books/ })).toHaveLength(2);
    expect(screen.getByRole("alert")).toHaveTextContent("We could not load products right now");
    expect(within(screen.getByRole("alert")).getByRole("link", { name: "Try again" })).toHaveAttribute("href", "/en");
    expect(screen.queryByRole("region", { name: "Top rated" })).not.toBeInTheDocument();
  });

  it("says so when the shop is up but has nothing to show", () => {
    renderWithIntl(<HomeSections sections={{ topRated: [], deals: [], newest: [], unavailable: false }} />);
    expect(screen.getByText("There are no products to show yet.")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations in %s with products, and when the shop is down", async (locale) => {
    const { container, unmount } = renderWithIntl(<HomeSections sections={sections()} />, locale);
    expect(await axe(container)).toHaveNoViolations();
    unmount();
    const down = renderWithIntl(<HomeSections sections={{ topRated: [], deals: [], newest: [], unavailable: true }} />, locale);
    expect(await axe(down.container)).toHaveNoViolations();
  });

  it("is available in Hindi", () => {
    renderWithIntl(<HomeSections sections={sections()} />, "hi");
    expect(screen.getByRole("heading", { level: 1, name: "Storefront में आपका स्वागत है" })).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "श्रेणी के अनुसार खरीदें" })).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "सबसे बड़ी छूट" })).toBeInTheDocument();
  });
});
