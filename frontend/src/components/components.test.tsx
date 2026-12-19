import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { axe } from "@/test/axe";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AppLocale } from "@/i18n/routing";
import { renderWithIntl } from "@/test/render";
import Footer from "./Footer";
import Header from "./Header";
import LanguageSwitcher from "./LanguageSwitcher";
import SearchForm from "./SearchForm";
import SiteShell from "./SiteShell";

// Next's router is not running in unit tests; give the language-aware Link a fixed location.
// Tests change `location.search` to simulate a page such as /en/search?q=kurta.
const location = vi.hoisted(() => ({ search: "" }));

vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en/search",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useSearchParams: () => new URLSearchParams(location.search),
}));

beforeEach(() => {
  location.search = "";
});

// The page frame is checked for accessibility (NFR-5) in both languages (NFR-7).
const LOCALES: AppLocale[] = ["en", "hi"];

describe("LanguageSwitcher", () => {
  it("lists both languages by their own names and marks the current one", () => {
    renderWithIntl(<LanguageSwitcher />, "en");
    const english = screen.getByRole("link", { name: "English" });
    const hindi = screen.getByRole("link", { name: "हिन्दी" });
    expect(english).toHaveAttribute("aria-current", "true");
    expect(hindi).not.toHaveAttribute("aria-current");
    expect(hindi).toHaveAttribute("lang", "hi");
  });

  it("keeps the visitor on the same page when switching", () => {
    renderWithIntl(<LanguageSwitcher />, "en");
    expect(screen.getByRole("link", { name: "English" })).toHaveAttribute("href", "/en/search");
    expect(screen.getByRole("link", { name: "हिन्दी" })).toHaveAttribute("href", "/hi/search");
  });

  it("keeps the search when switching language (F7)", () => {
    location.search = "q=%E0%A4%95%E0%A5%81%E0%A4%B0%E0%A5%8D%E0%A4%A4%E0%A4%BE&category=fashion&category=books";
    renderWithIntl(<LanguageSwitcher />, "en");

    for (const [name, prefix] of [["English", "/en/search"], ["हिन्दी", "/hi/search"]]) {
      const href = screen.getByRole("link", { name }).getAttribute("href")!;
      const url = new URL(href, "http://x");
      expect(url.pathname).toBe(prefix);
      expect(url.searchParams.get("q")).toBe("कुर्ता");
      expect(url.searchParams.getAll("category")).toEqual(["fashion", "books"]);
    }
  });

  it("adds no question mark when there is no search", () => {
    renderWithIntl(<LanguageSwitcher />, "en");
    expect(screen.getByRole("link", { name: "हिन्दी" }).getAttribute("href")).toBe("/hi/search");
  });

  it("is a labelled navigation region, in the visitor's language", () => {
    renderWithIntl(<LanguageSwitcher />, "hi");
    expect(screen.getByRole("navigation", { name: "भाषा चुनें" })).toBeInTheDocument();
  });
});

describe("SearchForm", () => {
  it("is a labelled search landmark that submits to the search page in the current language", () => {
    renderWithIntl(<SearchForm />, "hi");
    const form = screen.getByRole("search");
    expect(form).toHaveAttribute("action", "/hi/search");
    expect(form).toHaveAttribute("method", "get");
    const input = screen.getByRole("searchbox", { name: "उत्पाद खोजें" });
    expect(input).toHaveAttribute("name", "q");
    expect(input).toHaveAttribute("maxLength", "100"); // matches the backend limit
    expect(within(form).getByRole("button", { name: "खोजें" })).toBeInTheDocument();
  });

  it("accepts typing, including Hindi text", async () => {
    renderWithIntl(<SearchForm />, "en");
    const input = screen.getByRole("searchbox");
    await userEvent.type(input, "कुर्ता");
    expect(input).toHaveValue("कुर्ता");
  });
});

describe("Header", () => {
  it("has a home link, search and language switcher", () => {
    renderWithIntl(<Header />, "en");
    expect(screen.getByRole("banner")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Storefront home" })).toHaveAttribute("href", "/en");
    expect(screen.getByRole("search")).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Choose language" })).toBeInTheDocument();
  });

  it("links to the cart in each language", () => {
    renderWithIntl(<Header />, "en");
    expect(screen.getByRole("link", { name: "Cart" })).toHaveAttribute("href", "/en/cart");
  });

  it("links to the cart in Hindi", () => {
    renderWithIntl(<Header />, "hi");
    expect(screen.getByRole("link", { name: "कार्ट" })).toHaveAttribute("href", "/hi/cart");
  });
});

describe("Footer", () => {
  it("shows the year given", () => {
    renderWithIntl(<Footer year={2030} />, "en");
    expect(screen.getByText("© 2030 Storefront. All rights reserved.")).toBeInTheDocument();
  });

  it("shows the current year by default, including after New Year (F9)", () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    try {
      vi.setSystemTime(new Date("2027-01-02T10:00:00Z"));
      renderWithIntl(<Footer />, "en");
      expect(screen.getByText("© 2027 Storefront. All rights reserved.")).toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });

  it("is written in Hindi for Hindi pages", () => {
    renderWithIntl(<Footer year={2030} />, "hi");
    expect(screen.getByText("© 2030 Storefront. सर्वाधिकार सुरक्षित।")).toBeInTheDocument();
  });
});

describe("SiteShell", () => {
  it.each(LOCALES)("has the page landmarks and a working skip link in %s", async (locale) => {
    renderWithIntl(
      <SiteShell>
        <h1>Page title</h1>
      </SiteShell>,
      locale,
    );
    expect(screen.getByRole("banner")).toBeInTheDocument();
    expect(screen.getByRole("main")).toBeInTheDocument();
    expect(screen.getByRole("contentinfo")).toBeInTheDocument();

    // The skip link is the very first thing a keyboard user reaches, and it points at the main area.
    await userEvent.tab();
    const skip = screen.getAllByRole("link")[0];
    expect(skip).toHaveFocus();
    expect(skip).toHaveAttribute("href", "#main-content");
    expect(document.getElementById("main-content")).toBe(screen.getByRole("main"));
  });

  it.each(LOCALES)("has no automatically detectable accessibility violations in %s", async (locale) => {
    const { container } = renderWithIntl(
      <SiteShell>
        <h1>Page title</h1>
        <p>Some content</p>
      </SiteShell>,
      locale,
    );
    expect(await axe(container)).toHaveNoViolations();
  });

  it("the accessibility check really does catch problems", async () => {
    // Guards against a test setup that always passes: an unlabelled input must be reported.
    const { container } = renderWithIntl(
      <SiteShell>
        <h1>Page title</h1>
        <input type="text" />
      </SiteShell>,
    );
    await expect(axe(container)).resolves.not.toHaveNoViolations();
  });
});
