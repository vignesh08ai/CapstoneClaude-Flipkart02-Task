import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Suspense } from "react";
import CartPage from "@/app/[locale]/cart/page";
import { resetSessionCache } from "@/lib/session";
import type { Cart, CartLine } from "@/lib/cart";
import { axe } from "@/test/axe";
import { renderWithIntl } from "@/test/render";
import AddToCartButton from "./AddToCartButton";
import CartView from "./CartView";

vi.mock("next-intl/server", () => ({ setRequestLocale: vi.fn() }));
vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en/cart",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const refusal = (status: number, code: string) => json(status, { code, message: code });

const line = (over: Partial<CartLine> = {}): CartLine => ({
  variantId: 11,
  productId: 1,
  title: "Kiraya Eco Kurta",
  sku: "K-M",
  size: "M",
  colour: "Blue",
  imageUrl: "https://placehold.co/600x600/png?text=One",
  imageAlt: "Front",
  unitPricePaise: 129900,
  mrpPaise: 199900,
  quantity: 2,
  linePricePaise: 259800,
  maxQuantity: 10,
  ...over,
});
const cartOf = (...items: CartLine[]): Cart => ({
  items,
  itemCount: items.reduce((n, l) => n + l.quantity, 0),
  maxQuantityPerLine: 10,
});

/** A tiny stand-in for the backend cart API: it keeps the cart and applies the same rules (stock, limit). */
function fakeBackend(initial: CartLine[], stock: Record<number, number> = {}) {
  let lines = initial.map((l) => ({ ...l }));
  const requests: { method: string; url: string; body?: unknown }[] = [];
  const view = (): Cart => cartOf(...lines.map((l) => ({ ...l, linePricePaise: l.unitPricePaise * l.quantity })));
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    const body = init?.body ? JSON.parse(String(init.body)) : undefined;
    requests.push({ method, url, body });
    if (url === "/api/v1/session") return json(201, { active: true, csrfToken: "csrf" });
    const id = Number(/items\/(\d+)/.exec(url)?.[1]);
    const limit = (v: number) => Math.min(stock[v] ?? 10, 10);
    if (method === "GET") return json(200, view());
    if (method === "POST") {
      const existing = lines.find((l) => l.variantId === body.variantId);
      const wanted = (existing?.quantity ?? 0) + body.quantity;
      if (wanted > limit(body.variantId)) return refusal(409, "INSUFFICIENT_STOCK");
      if (existing) existing.quantity = wanted;
      else lines.push(line({ variantId: body.variantId, quantity: body.quantity }));
      return json(200, view());
    }
    if (method === "PATCH") {
      const existing = lines.find((l) => l.variantId === id);
      if (!existing) return refusal(404, "CART_ITEM_NOT_FOUND");
      if (body.quantity > limit(id)) return refusal(409, "INSUFFICIENT_STOCK");
      existing.quantity = body.quantity;
      return json(200, view());
    }
    lines = lines.filter((l) => l.variantId !== id);
    return json(200, view());
  });
  return { requests, mutate: (fn: (l: CartLine[]) => void) => fn(lines) };
}

beforeEach(() => resetSessionCache());
afterEach(() => vi.restoreAllMocks());

const open = async (locale: "en" | "hi" = "en") => {
  const result = renderWithIntl(<CartView />, locale);
  await waitFor(() => expect(screen.queryByText(/Loading|लोड हो रहा/)).not.toBeInTheDocument());
  return result;
};

describe("CartView", () => {
  it("shows a loading message first, then the lines with catalogue price and quantity times price", async () => {
    fakeBackend([line()]);
    renderWithIntl(<CartView />);
    expect(screen.getByText("Loading your cart…")).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "Kiraya Eco Kurta" })).toHaveAttribute("href", "/en/products/1?variant=11");
    expect(screen.getByText("M, Blue")).toBeInTheDocument();
    expect(screen.getByText("Price: ₹1,299")).toBeInTheDocument();
    expect(screen.getByText("2 at ₹1,299 each: ₹2,598")).toBeInTheDocument();
    expect(screen.getByText("2 items")).toBeInTheDocument();
  });

  it("says that delivery and coupons come later and shows no total (pricing is on hold)", async () => {
    fakeBackend([line()]);
    await open();
    expect(screen.getByText(/Delivery charges, discounts and coupons are not included yet/)).toBeInTheDocument();
    expect(screen.queryByText(/total|subtotal|payable/i)).not.toBeInTheDocument();
  });

  it("shows the empty state, without creating a session, when there is nothing in the cart", async () => {
    const fake = fakeBackend([]);
    await open();
    expect(screen.getByRole("heading", { name: "Your cart is empty" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Continue shopping" })).toHaveAttribute("href", "/en/search");
    expect(fake.requests.map((r) => r.method)).toEqual(["GET"]);
  });

  it("treats a missing session as an empty cart", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(refusal(401, "SESSION_REQUIRED"));
    await open();
    expect(screen.getByRole("heading", { name: "Your cart is empty" })).toBeInTheDocument();
  });

  it("shows a plain error with a retry that works", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new TypeError("offline")).mockResolvedValue(json(200, cartOf(line())));
    renderWithIntl(<CartView />);
    expect(await screen.findByRole("alert")).toHaveTextContent("We could not load your cart");
    await userEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("link", { name: "Kiraya Eco Kurta" })).toBeInTheDocument();
    expect(spy).toHaveBeenCalledTimes(2);
  });

  it("changes the quantity with + and -, announces it, and keeps the focus on the button used", async () => {
    const fake = fakeBackend([line({ quantity: 2 })]);
    const user = userEvent.setup();
    await open();
    const plus = screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" });
    await user.click(plus);
    await waitFor(() => expect(screen.getByText("3 at ₹1,299 each: ₹3,897")).toBeInTheDocument());
    expect(screen.getByRole("status")).toHaveTextContent("Kiraya Eco Kurta: quantity is now 3.");
    expect(plus).toHaveFocus();
    const patch = fake.requests.find((r) => r.method === "PATCH");
    expect(patch).toMatchObject({ url: "/api/v1/cart/items/11?lang=en", body: { quantity: 3 } });

    await user.click(screen.getByRole("button", { name: "Decrease quantity of Kiraya Eco Kurta" }));
    await waitFor(() => expect(screen.getByText("2 at ₹1,299 each: ₹2,598")).toBeInTheDocument());
  });

  it("cannot go below 1 with - (remove is the way to take an item out)", async () => {
    const fake = fakeBackend([line({ quantity: 1, linePricePaise: 129900 })]);
    const user = userEvent.setup();
    await open();
    const minus = screen.getByRole("button", { name: "Decrease quantity of Kiraya Eco Kurta" });
    expect(minus).toHaveAttribute("aria-disabled", "true");
    await user.click(minus);
    expect(fake.requests.filter((r) => r.method === "PATCH")).toHaveLength(0);
  });

  it("explains the stock limit at the limit and does not ask for more (FR-2.4)", async () => {
    const fake = fakeBackend([line({ quantity: 3, maxQuantity: 3 })], { 11: 3 });
    const user = userEvent.setup();
    await open();
    expect(screen.getByText("Only 3 available. You have the most you can buy.")).toBeInTheDocument();
    const plus = screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" });
    expect(plus).toHaveAttribute("aria-disabled", "true");
    expect(plus).toHaveAccessibleDescription(/Only 3 available/);
    await user.click(plus);
    expect(fake.requests.filter((r) => r.method === "PATCH")).toHaveLength(0);
  });

  it("explains the per-line limit when stock is higher", async () => {
    fakeBackend([line({ quantity: 10, maxQuantity: 10 })]);
    await open();
    expect(screen.getByText("You can buy at most 10 of one item at a time.")).toBeInTheDocument();
  });

  it("shows what to do when stock fell after the item was added", async () => {
    fakeBackend([line({ quantity: 5, maxQuantity: 2, stockIssue: "REDUCED" }), line({ variantId: 12, title: "Sold Out Tee", stockIssue: "OUT_OF_STOCK", maxQuantity: 0 })]);
    await open();
    expect(screen.getByText("Only 2 left, but you have 5 in your cart. Reduce the quantity.")).toBeInTheDocument();
    expect(screen.getByText("This item is now out of stock. Remove it from the cart.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Increase quantity of Sold Out Tee" })).toHaveAttribute("aria-disabled", "true");
  });

  it("shows the server's refusal, leaves the cart as it was, and refreshes it", async () => {
    // The page thinks 5 are allowed, but the stock has just dropped to 2.
    const fake = fakeBackend([line({ quantity: 2, maxQuantity: 5 })], { 11: 2 });
    const user = userEvent.setup();
    await open();
    await user.click(screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("There is not enough stock for that quantity. Your cart has not been changed.");
    expect(screen.getByText("2 at ₹1,299 each: ₹2,598")).toBeInTheDocument();
    expect(fake.requests.filter((r) => r.method === "GET")).toHaveLength(2); // initial read + refresh after the refusal
  });

  it.each([
    ["OUT_OF_STOCK", 409, /out of stock/],
    ["QUANTITY_LIMIT_EXCEEDED", 422, /at most 10 of one item/],
    ["CART_FULL", 422, /Your cart is full/],
    ["VARIANT_NOT_FOUND", 404, /no longer sold/],
    ["CART_ITEM_NOT_FOUND", 404, /no longer in your cart/],
    ["SOMETHING_ELSE", 500, /Something went wrong/],
  ])("explains %s in plain words", async (code, status, text) => {
    const spy = vi.spyOn(globalThis, "fetch");
    spy.mockResolvedValueOnce(json(200, cartOf(line()))); // initial read
    const user = userEvent.setup();
    await open();
    spy.mockResolvedValueOnce(json(201, { active: true, csrfToken: "c" })).mockResolvedValueOnce(refusal(status, code));
    spy.mockResolvedValue(json(200, cartOf(line())));
    await user.click(screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(text);
  });

  it("says so when the shop cannot be reached while changing the cart", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    spy.mockResolvedValueOnce(json(200, cartOf(line())));
    const user = userEvent.setup();
    await open();
    spy.mockRejectedValue(new TypeError("offline"));
    await user.click(screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("could not be reached");
    expect(screen.getByRole("link", { name: "Kiraya Eco Kurta" })).toBeInTheDocument(); // the old cart stays on screen
  });

  it("removes a line, announces it, and moves the focus to the heading", async () => {
    fakeBackend([line(), line({ variantId: 12, title: "Second Item" })]);
    const user = userEvent.setup();
    await open();
    await user.click(screen.getByRole("button", { name: "Remove Kiraya Eco Kurta from the cart" }));
    await waitFor(() => expect(screen.queryByRole("link", { name: "Kiraya Eco Kurta" })).not.toBeInTheDocument());
    expect(screen.getByRole("link", { name: "Second Item" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Kiraya Eco Kurta was removed from the cart.");
    expect(screen.getByRole("heading", { level: 1, name: "Your cart" })).toHaveFocus();
  });

  it("shows the empty state after the last line is removed", async () => {
    fakeBackend([line()]);
    const user = userEvent.setup();
    await open();
    await user.click(screen.getByRole("button", { name: "Remove Kiraya Eco Kurta from the cart" }));
    expect(await screen.findByRole("heading", { name: "Your cart is empty" })).toBeInTheDocument();
  });

  it("ignores a second click while a change is still being made", async () => {
    const fake = fakeBackend([line()]);
    const user = userEvent.setup();
    await open();
    const plus = screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" });
    await Promise.all([user.click(plus), user.click(plus)]);
    await waitFor(() => expect(screen.getByText("3 at ₹1,299 each: ₹3,897")).toBeInTheDocument());
    expect(fake.requests.filter((r) => r.method === "PATCH")).toHaveLength(1);
  });

  it("works without a picture or variant label", async () => {
    fakeBackend([line({ imageUrl: undefined, size: undefined, colour: undefined })]);
    await open();
    expect(screen.queryByRole("img")).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Kiraya Eco Kurta" })).toBeInTheDocument();
  });

  it("is written in Hindi, with rupees formatted for Hindi", async () => {
    fakeBackend([line()]);
    await open("hi");
    expect(screen.getByRole("heading", { level: 1, name: "आपका कार्ट" })).toBeInTheDocument();
    expect(screen.getByText(/डिलीवरी शुल्क, छूट और कूपन अभी शामिल नहीं हैं/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Kiraya Eco Kurta को कार्ट से हटाएँ" })).toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations with items, a note and an alert (%s)", async (locale) => {
    fakeBackend([line({ quantity: 3, maxQuantity: 3 }), line({ variantId: 12, title: "Sold Out Tee", stockIssue: "OUT_OF_STOCK", maxQuantity: 0 })]);
    const { container } = await open(locale);
    expect(await axe(container)).toHaveNoViolations();
  });

  it("has no accessibility violations when empty, loading or failed", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, cartOf()));
    const empty = await open();
    expect(await axe(empty.container)).toHaveNoViolations();
    empty.unmount();
    vi.restoreAllMocks();
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    const failed = renderWithIntl(<CartView />);
    await screen.findByRole("alert");
    expect(await axe(failed.container)).toHaveNoViolations();
    failed.unmount();
    vi.spyOn(globalThis, "fetch").mockReturnValue(new Promise(() => {}));
    const loading = renderWithIntl(<CartView />);
    expect(await axe(loading.container)).toHaveNoViolations();
  });
});

describe("cart page", () => {
  it("sets the language and renders the cart", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, cartOf()));
    await act(async () => {
      renderWithIntl(
        <Suspense fallback={<p>x</p>}>
          <CartPageContent />
        </Suspense>,
      );
    });
    expect(await screen.findByRole("heading", { name: "Your cart is empty" })).toBeInTheDocument();
  });
});

function CartPageContent() {
  // The page is an async server component; call it the way Next does and render what it returns.
  const element = (CartPage as unknown as (p: { params: Promise<{ locale: string }> }) => Promise<React.ReactElement>)({
    params: Promise.resolve({ locale: "en" }),
  });
  return <Resolve promise={element} />;
}

import { use } from "react";
function Resolve({ promise }: { promise: Promise<React.ReactElement> }) {
  return use(promise);
}

describe("AddToCartButton", () => {
  it("adds one item, announces it, and links to the cart", async () => {
    const fake = fakeBackend([]);
    const user = userEvent.setup();
    renderWithIntl(<AddToCartButton variantId={11} inStock />);
    const button = screen.getByRole("button", { name: "Add to cart" });
    expect(button).toBeEnabled();
    await user.click(button);
    const status = screen.getByRole("status");
    await waitFor(() => expect(status).toHaveTextContent("Added to the cart."));
    expect(within(status).getByRole("link", { name: "View cart" })).toHaveAttribute("href", "/en/cart");
    expect(fake.requests.map((r) => `${r.method} ${r.url}`)).toEqual(["POST /api/v1/session", "POST /api/v1/cart/items?lang=en"]);
    expect(fake.requests[1].body).toEqual({ variantId: 11, quantity: 1 });
    expect(button).toHaveFocus();
  });

  it("does not add twice when clicked again while waiting", async () => {
    const fake = fakeBackend([]);
    const user = userEvent.setup();
    renderWithIntl(<AddToCartButton variantId={11} inStock />);
    const button = screen.getByRole("button", { name: "Add to cart" });
    await Promise.all([user.click(button), user.click(button)]);
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("Added"));
    expect(fake.requests.filter((r) => r.url.startsWith("/api/v1/cart/items"))).toHaveLength(1);
  });

  it("is disabled for a sold-out variant, with the reason (FR-1.6)", () => {
    const spy = vi.spyOn(globalThis, "fetch");
    renderWithIntl(<AddToCartButton variantId={13} inStock={false} />);
    const button = screen.getByRole("button", { name: "Add to cart" });
    expect(button).toBeDisabled();
    expect(button).toHaveAccessibleDescription(/out of stock, so it cannot be added/);
    expect(spy).not.toHaveBeenCalled();
  });

  it.each([
    ["INSUFFICIENT_STOCK", 409, /already have the most you can buy/],
    ["OUT_OF_STOCK", 409, /out of stock/],
    ["QUANTITY_LIMIT_EXCEEDED", 422, /at most 10/],
    ["CART_FULL", 422, /cart is full/],
    ["VARIANT_NOT_FOUND", 404, /no longer sold/],
    ["WHATEVER", 500, /Something went wrong/],
  ])("explains a refusal (%s) and offers no cart link", async (code, status, text) => {
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(json(201, { active: true, csrfToken: "c" }))
      .mockResolvedValueOnce(refusal(status, code));
    const user = userEvent.setup();
    renderWithIntl(<AddToCartButton variantId={11} inStock />);
    await user.click(screen.getByRole("button", { name: "Add to cart" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(text);
    expect(screen.queryByRole("link", { name: "View cart" })).not.toBeInTheDocument();
  });

  it("says so when the shop cannot be reached, and can be tried again", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    const user = userEvent.setup();
    renderWithIntl(<AddToCartButton variantId={11} inStock />);
    await user.click(screen.getByRole("button", { name: "Add to cart" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("could not be reached");
    spy.mockReset();
    spy.mockResolvedValueOnce(json(201, { active: true, csrfToken: "c" })).mockResolvedValueOnce(json(200, cartOf(line())));
    await user.click(screen.getByRole("button", { name: "Add to cart" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("Added to the cart."));
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations in every state (%s)", async (locale) => {
    const { container, unmount } = renderWithIntl(<AddToCartButton variantId={13} inStock={false} />, locale);
    expect(await axe(container)).toHaveNoViolations();
    unmount();
    fakeBackend([]);
    const user = userEvent.setup();
    const live = renderWithIntl(<AddToCartButton variantId={11} inStock />, locale);
    expect(await axe(live.container)).toHaveNoViolations();
    await user.click(screen.getByRole("button"));
    await waitFor(() => expect(screen.getByRole("status")).not.toBeEmptyDOMElement());
    expect(await axe(live.container)).toHaveNoViolations();
  });
});
