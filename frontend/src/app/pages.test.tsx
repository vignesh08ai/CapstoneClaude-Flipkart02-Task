import { act, screen } from "@testing-library/react";
import { Suspense } from "react";
import { axe } from "@/test/axe";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AppLocale } from "@/i18n/routing";
import { renderWithIntl } from "@/test/render";
import CatchAll from "./[locale]/[...rest]/page";
import NotFound from "./[locale]/not-found";
import HomePage from "./[locale]/page";
import SearchPage from "./[locale]/search/page";

const setRequestLocale = vi.hoisted(() => vi.fn());
vi.mock("next-intl/server", () => ({ setRequestLocale }));
vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

// Pages are checked in English and Hindi (NFR-7), and for accessibility (NFR-5).
beforeEach(() => setRequestLocale.mockClear());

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
const searchParams = (q?: string | string[]) => Promise.resolve({ q });

describe("home page", () => {
  it.each([
    ["en", "Welcome to Storefront"],
    ["hi", "Storefront में आपका स्वागत है"],
  ] as const)("shows its heading in %s and tells Next which language to render", async (locale, heading) => {
    await renderPage(<HomePage params={params(locale)} />, locale);

    expect(await screen.findByRole("heading", { level: 1, name: heading })).toBeInTheDocument();
    expect(setRequestLocale).toHaveBeenCalledWith(locale);
  });

  it("has exactly one h1 and no accessibility violations", async () => {
    const { container } = await renderPage(<HomePage params={params("en")} />);
    await screen.findByRole("heading", { level: 1 });

    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
    expect(await axe(container)).toHaveNoViolations();
  });
});

describe("search page", () => {
  it("shows a placeholder without a keyword", async () => {
    await renderPage(<SearchPage params={params("en")} searchParams={searchParams()} />);

    expect(await screen.findByRole("heading", { level: 1, name: "Search results" })).toBeInTheDocument();
    expect(screen.queryByText(/You searched for/)).not.toBeInTheDocument();
  });

  it("repeats the keyword the visitor typed, in their language", async () => {
    await renderPage(<SearchPage params={params("hi")} searchParams={searchParams("कुर्ता")} />, "hi");

    expect(await screen.findByText("आपने खोजा: कुर्ता")).toBeInTheDocument();
  });

  it("shows markup typed into the search box as plain text, never as HTML", async () => {
    const attack = '<img src=x onerror="alert(1)"><script>alert(2)</script>';
    const { container } = await renderPage(<SearchPage params={params("en")} searchParams={searchParams(attack)} />);

    expect(await screen.findByText(`You searched for: ${attack}`)).toBeInTheDocument();
    expect(container.querySelector("script")).toBeNull();
    expect(container.querySelector("img")).toBeNull();
  });

  it("uses only the first keyword when the parameter is repeated, and trims spaces", async () => {
    await renderPage(<SearchPage params={params("en")} searchParams={searchParams(["  shirt  ", "ignored"])} />);

    expect(await screen.findByText("You searched for: shirt")).toBeInTheDocument();
  });

  it("cuts an overlong keyword to the backend's 100-character limit", async () => {
    await renderPage(<SearchPage params={params("en")} searchParams={searchParams("a".repeat(250))} />);

    expect(await screen.findByText(`You searched for: ${"a".repeat(100)}`)).toBeInTheDocument();
  });

  it("treats a blank keyword as no keyword", async () => {
    await renderPage(<SearchPage params={params("en")} searchParams={searchParams("   ")} />);

    await screen.findByRole("heading", { level: 1 });
    expect(screen.queryByText(/You searched for/)).not.toBeInTheDocument();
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
