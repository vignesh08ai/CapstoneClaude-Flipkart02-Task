import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { NextIntlClientProvider } from "next-intl";
import { renderToString } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { axe } from "@/test/axe";
import { messages, renderWithIntl } from "@/test/render";
import { addToCart, removeCartItem, setCartQuantity } from "@/lib/cart";
import { resetSessionCache } from "@/lib/session";
import AddToCartButton from "./AddToCartButton";
import CartLink from "./CartLink";
import Header from "./Header";

vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const cartOf = (itemCount: number) => ({ items: [], itemCount, maxQuantityPerLine: 10, shipments: [], totals: {} });

/** A stand-in backend: with a session the cart holds `count` items; adding one more raises it. */
function backend(options: { session: boolean; count?: number }) {
  let count = options.count ?? 0;
  let active = options.session;
  const requests: string[] = [];
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    requests.push(`${method} ${url}`);
    if (url === "/api/v1/session") return method === "POST" ? ((active = true), json(201, { active, csrfToken: "c" })) : json(200, { active, csrfToken: active ? "c" : undefined });
    if (method === "POST") return json(200, cartOf((count += 1)));
    if (method === "PATCH") return json(200, cartOf((count = 9)));
    if (method === "DELETE") return json(200, cartOf((count = 0)));
    return json(200, cartOf(count));
  });
  return requests;
}

afterEach(() => {
  vi.restoreAllMocks();
  resetSessionCache();
});

describe("the cart link in the header", () => {
  it("is plain 'Cart' in the server-built HTML, which is shared by every visitor, even when this browser has a count", async () => {
    backend({ session: true, count: 3 });
    const { unmount } = renderWithIntl(<CartLink />, "en");
    await screen.findByRole("link", { name: "Cart, 3 items" });
    unmount();
    const html = renderToString(
      <NextIntlClientProvider locale="en" messages={messages.en} timeZone="Asia/Kolkata">
        <CartLink />
      </NextIntlClientProvider>,
    );
    expect(html).toContain(">Cart</a>");
    expect(html).not.toContain("aria-label");
    expect(html).not.toContain("cart-count");
  });

  it("shows the number of items and puts it in the link's accessible name", async () => {
    backend({ session: true, count: 3 });
    renderWithIntl(<Header />, "en");
    const link = await screen.findByRole("link", { name: "Cart, 3 items" });
    expect(link).toHaveAttribute("href", "/en/cart");
    expect(link).toHaveTextContent("Cart3");
  });

  it("says '1 item' for one", async () => {
    backend({ session: true, count: 1 });
    renderWithIntl(<Header />, "en");
    expect(await screen.findByRole("link", { name: "Cart, 1 item" })).toBeInTheDocument();
  });

  it("is written in Hindi", async () => {
    backend({ session: true, count: 3 });
    renderWithIntl(<Header />, "hi");
    expect(await screen.findByRole("link", { name: "कार्ट, 3 वस्तुएँ" })).toHaveAttribute("href", "/hi/cart");
  });

  it("is plain 'Cart' for a guest with no session, and creates no session", async () => {
    const requests = backend({ session: false });
    renderWithIntl(<Header />, "en");
    await waitFor(() => expect(requests).toContain("GET /api/v1/session"));
    expect(screen.getByRole("link", { name: "Cart" })).toBeInTheDocument();
    expect(requests).toEqual(["GET /api/v1/session"]); // no cart request, and certainly no POST
  });

  it("shows no count for an empty cart", async () => {
    const requests = backend({ session: true, count: 0 });
    renderWithIntl(<Header />, "en");
    await waitFor(() => expect(requests).toContain("GET /api/v1/cart?lang=en"));
    expect(screen.getByRole("link", { name: "Cart" })).toHaveTextContent(/^Cart$/);
  });

  it("hides the count, and keeps the whole header working, when the cart cannot be read", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    renderWithIntl(<Header />, "en");
    await waitFor(() => expect(spy).toHaveBeenCalled());
    expect(screen.getByRole("link", { name: "Cart" })).toBeInTheDocument();
    expect(screen.getByRole("search")).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Choose language" })).toBeInTheDocument();
  });

  it("hides the count when the server answers with an error", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async () => json(500, { code: "INTERNAL_ERROR", message: "boom" }));
    renderWithIntl(<Header />, "en");
    await waitFor(() => expect(spy).toHaveBeenCalled());
    expect(screen.getByRole("link", { name: "Cart" })).toBeInTheDocument();
  });

  it("updates, with no reload, when an item is added from the product page", async () => {
    const requests = backend({ session: false });
    const user = userEvent.setup();
    renderWithIntl(
      <>
        <Header />
        <AddToCartButton variantId={11} inStock />
      </>,
      "en",
    );
    await waitFor(() => expect(requests).toContain("GET /api/v1/session"));
    await user.click(screen.getByRole("button", { name: "Add to cart" }));
    expect(await screen.findByRole("link", { name: "Cart, 1 item" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Add to cart" }));
    expect(await screen.findByRole("link", { name: "Cart, 2 items" })).toBeInTheDocument();
  });

  it("updates after a quantity change and after a removal", async () => {
    backend({ session: true, count: 2 });
    renderWithIntl(<Header />, "en");
    await screen.findByRole("link", { name: "Cart, 2 items" });
    await act(async () => {
      await setCartQuantity(1, 9, "en");
    });
    expect(screen.getByRole("link", { name: "Cart, 9 items" })).toBeInTheDocument();
    await act(async () => {
      await removeCartItem(1, "en");
    });
    expect(screen.getByRole("link", { name: "Cart" })).toBeInTheDocument();
  });

  it("keeps showing the count after a failed add", async () => {
    backend({ session: true, count: 4 });
    renderWithIntl(<Header />, "en");
    await screen.findByRole("link", { name: "Cart, 4 items" });
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => json(409, { code: "INSUFFICIENT_STOCK", message: "no" }));
    await expect(addToCart(1, 99, "en")).rejects.toBeTruthy();
    expect(screen.getByRole("link", { name: "Cart, 4 items" })).toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations with a count (%s)", async (locale) => {
    backend({ session: true, count: 3 });
    const { container } = renderWithIntl(<Header />, locale);
    await screen.findByRole("link", { name: locale === "en" ? "Cart, 3 items" : "कार्ट, 3 वस्तुएँ" });
    expect(await axe(container)).toHaveNoViolations();
  });
});
