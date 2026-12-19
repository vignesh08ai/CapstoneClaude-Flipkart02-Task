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
  percentOff: 35,
  quantity: 2,
  linePricePaise: 259800,
  lineMrpPaise: 399800,
  couponSharePaise: 0,
  sellerId: 5,
  maxQuantity: 10,
  ...over,
});

/** The sample coupons of the backend, as far as the page needs them: code to the rule the stand-in applies. */
const COUPONS: Record<string, { percent?: number; cap?: number; flat?: number; min: number; refuse?: [number, string] }> = {
  SAVE10: { percent: 10, cap: 15000, min: 0 },
  FLAT100: { flat: 10000, min: 99900 },
  OLDDEAL: { min: 0, refuse: [422, "COUPON_EXPIRED"] },
  SOON50: { min: 0, refuse: [422, "COUPON_NOT_YET_VALID"] },
  USEDUP: { min: 0, refuse: [422, "COUPON_USAGE_LIMIT_REACHED"] },
  SLOW: { min: 0, refuse: [429, "RATE_LIMITED"] },
};

/**
 * What the server would answer for these lines and this coupon: one shipment per seller, delivery Rs 40 unless the
 * shipment is Rs 500 or more after discounts, a coupon that no longer qualifies shown as not applied. The page
 * only shows these numbers, so the tests only need them to be consistent (the arithmetic is tested in the backend).
 */
function cartOf(items: CartLine[], couponCode?: string): Cart {
  const itemsValue = items.reduce((n, l) => n + l.unitPricePaise * l.quantity, 0);
  const rule = couponCode ? COUPONS[couponCode] : undefined;
  const qualifies = rule !== undefined && itemsValue >= rule.min;
  const discount = !rule || !qualifies ? 0 : Math.min(itemsValue, rule.flat ?? Math.min(Math.round((itemsValue * (rule.percent ?? 0)) / 100), rule.cap ?? Infinity));
  const priced = items.map((l, i) => {
    const total = l.unitPricePaise * l.quantity;
    const share = itemsValue === 0 ? 0 : i === items.length - 1 ? discount - items.slice(0, -1).reduce((n, o) => n + Math.floor((discount * o.unitPricePaise * o.quantity) / itemsValue), 0) : Math.floor((discount * total) / itemsValue);
    return { ...l, linePricePaise: total, lineMrpPaise: l.mrpPaise * l.quantity, couponSharePaise: share };
  });
  const sellers = [...new Set(priced.map((l) => l.sellerId))];
  const shipments = sellers.map((sellerId) => {
    const mine = priced.filter((l) => l.sellerId === sellerId);
    const value = mine.reduce((n, l) => n + l.linePricePaise, 0);
    const share = mine.reduce((n, l) => n + l.couponSharePaise, 0);
    const after = value - share;
    const free = after >= 50000;
    return {
      sellerId,
      sellerName: sellerId === 5 ? "Sunrise Wholesale" : "BlueOak",
      variantIds: mine.map((l) => l.variantId),
      itemsValuePaise: value,
      couponSharePaise: share,
      valueAfterDiscountsPaise: after,
      deliveryChargePaise: free ? 0 : 4000,
      freeDelivery: free,
      freeDeliveryRemainingPaise: free ? 0 : 50000 - after,
      totalPaise: after + (free ? 0 : 4000),
    };
  });
  const mrpTotal = priced.reduce((n, l) => n + l.lineMrpPaise, 0);
  const delivery = shipments.reduce((n, sh) => n + sh.deliveryChargePaise, 0);
  return {
    items: priced,
    itemCount: items.reduce((n, l) => n + l.quantity, 0),
    maxQuantityPerLine: 10,
    ...(couponCode && rule
      ? {
          coupon: {
            code: couponCode,
            applied: qualifies,
            discountPaise: discount,
            minOrderPaise: rule.min,
            ...(qualifies ? {} : { problem: { code: "COUPON_MIN_ORDER_NOT_MET", message: "below the minimum" } }),
          },
        }
      : {}),
    shipments,
    totals: {
      mrpTotalPaise: mrpTotal,
      itemsValuePaise: itemsValue,
      productDiscountPaise: mrpTotal - itemsValue,
      couponDiscountPaise: discount,
      deliveryPaise: delivery,
      grandTotalPaise: itemsValue - discount + delivery,
    },
  };
}

/** A tiny stand-in for the backend cart API: it keeps the cart and applies the same rules (stock, limit, coupons). */
function fakeBackend(initial: CartLine[], stock: Record<number, number> = {}, startCoupon?: string) {
  let lines = initial.map((l) => ({ ...l }));
  let coupon = startCoupon;
  let hold: Promise<void> | undefined; // when set, quantity changes wait for it (to test what happens while a change is in progress)
  const requests: { method: string; url: string; body?: unknown }[] = [];
  const view = (): Cart => cartOf(lines, coupon);
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    const body = init?.body ? JSON.parse(String(init.body)) : undefined;
    requests.push({ method, url, body });
    if (url === "/api/v1/session") return json(201, { active: true, csrfToken: "csrf" });
    if (url.startsWith("/api/v1/cart/coupon")) {
      if (method === "DELETE") {
        coupon = undefined;
        return json(200, view());
      }
      const rule = COUPONS[String(body.code).trim().toUpperCase()];
      if (!rule) return refusal(404, "COUPON_NOT_FOUND");
      if (lines.length === 0) return refusal(422, "CART_EMPTY");
      if (rule.refuse) return refusal(rule.refuse[0], rule.refuse[1]);
      if (lines.reduce((n, l) => n + l.unitPricePaise * l.quantity, 0) < rule.min) return refusal(422, "COUPON_MIN_ORDER_NOT_MET");
      coupon = String(body.code).trim().toUpperCase();
      return json(200, view());
    }
    const id = Number(/items\/(\d+)/.exec(url)?.[1]);
    const limit = (v: number) => Math.min(stock[v] ?? 10, 10);
    if (method === "GET") return json(200, view());
    if (method === "POST") {
      if (hold) await hold;
      const existing = lines.find((l) => l.variantId === body.variantId);
      const wanted = (existing?.quantity ?? 0) + body.quantity;
      if (wanted > limit(body.variantId)) return refusal(409, "INSUFFICIENT_STOCK");
      if (existing) existing.quantity = wanted;
      else lines.push(line({ variantId: body.variantId, quantity: body.quantity }));
      return json(200, view());
    }
    if (method === "PATCH") {
      if (hold) await hold;
      const existing = lines.find((l) => l.variantId === id);
      if (!existing) return refusal(404, "CART_ITEM_NOT_FOUND");
      if (body.quantity > limit(id)) return refusal(409, "INSUFFICIENT_STOCK");
      existing.quantity = body.quantity;
      return json(200, view());
    }
    lines = lines.filter((l) => l.variantId !== id);
    return json(200, view());
  });
  return { requests, mutate: (fn: (l: CartLine[]) => void) => fn(lines), holdChanges: (until: Promise<void>) => { hold = until; } };
}

beforeEach(() => resetSessionCache());
afterEach(() => vi.restoreAllMocks());

const open = async (locale: "en" | "hi" = "en") => {
  const result = renderWithIntl(<CartView />, locale);
  await waitFor(() => expect(screen.queryByText(/Loading|लोड हो रहा/)).not.toBeInTheDocument());
  return result;
};

describe("CartView", () => {
  it("links to the checkout from a cart with items, in both languages, and not from an empty cart", async () => {
    fakeBackend([line()]);
    const { unmount } = await open();
    expect(screen.getByRole("link", { name: "Proceed to checkout" })).toHaveAttribute("href", "/en/checkout");
    unmount();
    fakeBackend([line()]);
    const hindi = await open("hi");
    expect(screen.getByRole("link", { name: "चेकआउट पर जाएँ" })).toHaveAttribute("href", "/hi/checkout");
    hindi.unmount();
    vi.restoreAllMocks();
    fakeBackend([]);
    await open();
    expect(screen.queryByRole("link", { name: "Proceed to checkout" })).not.toBeInTheDocument();
  });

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

  it("shows each line's % off with the M.R.P. struck through and readable by a screen reader (FR-2.5)", async () => {
    fakeBackend([line(), line({ variantId: 12, title: "Plain Tee", unitPricePaise: 49900, mrpPaise: 49900, percentOff: 0, quantity: 1 })]);
    await open();
    expect(screen.getByText("35% off")).toBeInTheDocument();
    const mrp = screen.getByText("₹1,999").closest("s");
    expect(mrp).not.toBeNull();
    expect(mrp).toHaveTextContent("M.R.P. ₹1,999");
    expect(within(mrp as HTMLElement).getByText("M.R.P.", { exact: false })).toHaveClass("visually-hidden");
    // a line with no discount shows no M.R.P. and no "% off"
    const plain = screen.getByRole("link", { name: "Plain Tee" }).closest("li") as HTMLElement;
    expect(within(plain).queryByText(/% off/)).not.toBeInTheDocument();
    expect(plain.querySelector("s")).toBeNull();
  });

  it("no longer says that delivery and coupons come later, and shows the price details instead (FR-2.2)", async () => {
    fakeBackend([line()]);
    await open();
    expect(screen.queryByText(/not included yet|come later|later step/i)).not.toBeInTheDocument();
    const summary = screen.getByRole("region", { name: "Price details" });
    expect(within(summary).getByText("Price (2 items), at M.R.P.").nextSibling).toHaveTextContent("₹3,998");
    expect(within(summary).getByText("Discount on M.R.P.").nextSibling).toHaveTextContent("−₹1,400");
    expect(within(summary).getByText("Delivery charges").nextSibling).toHaveTextContent("Free");
    expect(within(summary).getByText("Total to pay").nextSibling).toHaveTextContent("₹2,598");
    expect(within(summary).getByText("You save ₹1,400 on this order.")).toBeInTheDocument();
  });

  it("shows a delivery charge for each seller's shipment and says which is free (FR-2.9)", async () => {
    fakeBackend([line({ quantity: 1 }), line({ variantId: 12, title: "Small Book", sellerId: 9, unitPricePaise: 29900, mrpPaise: 29900, percentOff: 0, quantity: 1 }), line({ variantId: 13, title: "Big Tee", unitPricePaise: 60000, mrpPaise: 60000, percentOff: 0, quantity: 1 })]);
    await open();
    const first = screen.getByRole("region", { name: "Sold by Sunrise Wholesale" });
    expect(within(first).getByText("Free delivery")).toBeInTheDocument();
    expect(within(first).getByRole("link", { name: "Kiraya Eco Kurta" })).toBeInTheDocument();
    expect(within(first).getByRole("link", { name: "Big Tee" })).toBeInTheDocument();
    const second = screen.getByRole("region", { name: "Sold by BlueOak" });
    expect(within(second).getByText("Delivery: ₹40")).toBeInTheDocument();
    expect(within(second).getByText("Add ₹201 more from this seller to get free delivery.")).toBeInTheDocument();
    expect(within(second).queryByText("Free delivery")).not.toBeInTheDocument();
    const summary = screen.getByRole("region", { name: "Price details" });
    expect(within(summary).getByText("Delivery charges").nextSibling).toHaveTextContent("₹40");
    expect(within(summary).getByText("Total to pay").nextSibling).toHaveTextContent("₹2,238");
  });

  it("recalculates the totals after a quantity change and a removal", async () => {
    fakeBackend([line({ quantity: 1 }), line({ variantId: 12, title: "Second Item", unitPricePaise: 10000, mrpPaise: 10000, percentOff: 0, quantity: 1, sellerId: 9 })]);
    const user = userEvent.setup();
    await open();
    const total = () => within(screen.getByRole("region", { name: "Price details" })).getByText("Total to pay").nextSibling;
    expect(total()).toHaveTextContent("₹1,439"); // 1,299 + 100 + Rs 40 for the small second shipment
    await user.click(screen.getByRole("button", { name: "Increase quantity of Second Item" }));
    await waitFor(() => expect(total()).toHaveTextContent("₹1,539"));
    await user.click(screen.getByRole("button", { name: "Remove Second Item from the cart" }));
    await waitFor(() => expect(total()).toHaveTextContent("₹1,299"));
  });

  it("applies a coupon, announces the saving, shows it in the price details and moves the focus to the Coupon heading", async () => {
    const fake = fakeBackend([line({ quantity: 1 })]);
    const user = userEvent.setup();
    await open();
    await user.type(screen.getByLabelText("Coupon code"), " save10 ");
    await user.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("Coupon SAVE10 applied. You save ₹129.90."));
    expect(fake.requests.find((r) => r.url.startsWith("/api/v1/cart/coupon"))).toMatchObject({ method: "POST", url: "/api/v1/cart/coupon?lang=en", body: { code: "save10" } });
    expect(screen.getByRole("heading", { name: "Coupon" })).toHaveFocus();
    const summary = screen.getByRole("region", { name: "Price details" });
    expect(within(summary).getByText("Coupon SAVE10").nextSibling).toHaveTextContent("−₹129.90");
    expect(within(summary).getByText("Total to pay").nextSibling).toHaveTextContent("₹1,169.10");
    expect(screen.queryByLabelText("Coupon code")).not.toBeInTheDocument();
  });

  it("removes the coupon, announces it and puts the cursor back in the code box", async () => {
    const fake = fakeBackend([line({ quantity: 1 })], {}, "SAVE10");
    const user = userEvent.setup();
    await open();
    expect(screen.getByText("Coupon SAVE10 applied. You save ₹129.90.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Remove coupon SAVE10" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("The coupon was removed."));
    expect(fake.requests.find((r) => r.method === "DELETE")).toMatchObject({ method: "DELETE", url: "/api/v1/cart/coupon?lang=en" });
    expect(screen.getByLabelText("Coupon code")).toHaveFocus();
    expect(within(screen.getByRole("region", { name: "Price details" })).queryByText("Coupon SAVE10")).not.toBeInTheDocument();
    expect(within(screen.getByRole("region", { name: "Price details" })).getByText("Total to pay").nextSibling).toHaveTextContent("₹1,299");
  });

  it.each([
    ["NOPE", /was not found/],
    ["OLDDEAL", /has expired/],
    ["SOON50", /not valid yet/],
    ["USEDUP", /used the maximum number of times/],
    ["FLAT100", /minimum order value/],
    ["SLOW", /Too many coupon attempts/],
  ])("tells the visitor in plain words why the coupon %s was refused, and keeps the cart as it was", async (code, reason) => {
    fakeBackend([line({ quantity: 1, unitPricePaise: 49900, mrpPaise: 49900, percentOff: 0 })]);
    const user = userEvent.setup();
    await open();
    await user.type(screen.getByLabelText("Coupon code"), code);
    await user.click(screen.getByRole("button", { name: "Apply" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(reason);
    expect(screen.getByLabelText("Coupon code")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("Coupon code")).toHaveAccessibleDescription(alert.textContent as string);
    expect(screen.getByLabelText("Coupon code")).toHaveFocus();
    expect(screen.getByLabelText("Coupon code")).toHaveValue(code); // so it can be corrected
    expect(within(screen.getByRole("region", { name: "Price details" })).getByText("Total to pay").nextSibling).toHaveTextContent("₹539");
  });

  it("asks for a code when the box is empty, without calling the server", async () => {
    const fake = fakeBackend([line()]);
    const user = userEvent.setup();
    await open();
    await user.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Enter a coupon code first.");
    expect(fake.requests.filter((r) => r.url.startsWith("/api/v1/cart/coupon"))).toHaveLength(0);
  });

  it("explains that a coupon cannot be applied to an empty cart, and a lost connection", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    spy.mockResolvedValueOnce(json(200, cartOf([line()])));
    const user = userEvent.setup();
    await open();
    spy.mockResolvedValueOnce(json(201, { active: true, csrfToken: "c" })).mockResolvedValueOnce(refusal(422, "CART_EMPTY"));
    await user.type(screen.getByLabelText("Coupon code"), "SAVE10");
    await user.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Add an item to your cart before applying a coupon.");
    spy.mockRejectedValue(new TypeError("offline"));
    await user.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("could not be reached"));
    spy.mockResolvedValue(refusal(500, "WHATEVER"));
    await user.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("Something went wrong"));
  });

  it("says so, in the live region and on the page, when a coupon stops qualifying after a change, and charges nothing for it", async () => {
    fakeBackend([line({ quantity: 5, unitPricePaise: 29900, mrpPaise: 29900, percentOff: 0 })], {}, "FLAT100");
    const user = userEvent.setup();
    await open();
    expect(screen.getByText("Coupon FLAT100 applied. You save ₹100.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Decrease quantity of Kiraya Eco Kurta" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("quantity is now 4."));
    expect(screen.getByText("Coupon FLAT100 applied. You save ₹100.")).toBeInTheDocument(); // 4 x 299 still qualifies
    await user.click(screen.getByRole("button", { name: "Decrease quantity of Kiraya Eco Kurta" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("quantity is now 3."));
    // both on the page and in the live region (the page text is the one with a Remove button next to it)
    await waitFor(() => expect(screen.getAllByText(/Coupon FLAT100 is not being used: your items are worth less than the minimum of ₹999 for this coupon\./)).toHaveLength(2));
    expect(screen.getByRole("status")).toHaveTextContent("Coupon FLAT100 is not being used");
    const summary = screen.getByRole("region", { name: "Price details" });
    expect(within(summary).queryByText("Coupon FLAT100")).not.toBeInTheDocument();
    expect(within(summary).getByText("Total to pay").nextSibling).toHaveTextContent("₹897");
    // it can be removed, and another tried
    expect(screen.getByLabelText("Coupon code")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Remove coupon FLAT100" }));
    await waitFor(() => expect(screen.queryByText(/is not being used/)).not.toBeInTheDocument());
  });

  it("explains each reason a coupon on the cart is no longer used", async () => {
    for (const [code, text] of [
      ["COUPON_EXPIRED", /it has expired/],
      ["COUPON_NOT_YET_VALID", /it is not valid yet/],
      ["COUPON_USAGE_LIMIT_REACHED", /used the maximum number of times/],
      ["SOMETHING_NEW", /cannot be used on this cart/],
    ] as const) {
      const base = cartOf([line()]);
      vi.spyOn(globalThis, "fetch").mockResolvedValue(
        json(200, { ...base, coupon: { code: "X1", applied: false, discountPaise: 0, minOrderPaise: 0, problem: { code, message: code } } }),
      );
      const view = await open();
      expect(screen.getAllByText(text).length).toBeGreaterThan(0); // on the page and in the live region
      view.unmount();
      vi.restoreAllMocks();
    }
  });

  it("keeps the amounts in Indian digit grouping in Hindi", async () => {
    fakeBackend([line({ quantity: 1, unitPricePaise: 20_000_000, mrpPaise: 20_000_000, percentOff: 0 })], {}, "SAVE10");
    await open("hi");
    const summary = screen.getByRole("region", { name: "कीमत का विवरण" });
    expect(within(summary).getByText("कुल देय राशि").nextSibling).toHaveTextContent("₹1,99,850");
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
    const spy = vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new TypeError("offline")).mockResolvedValue(json(200, cartOf([line()])));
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
    spy.mockResolvedValueOnce(json(200, cartOf([line()]))); // initial read
    const user = userEvent.setup();
    await open();
    spy.mockResolvedValueOnce(json(201, { active: true, csrfToken: "c" })).mockResolvedValueOnce(refusal(status, code));
    spy.mockResolvedValue(json(200, cartOf([line()])));
    await user.click(screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(text);
  });

  it("says so when the shop cannot be reached while changing the cart", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    spy.mockResolvedValueOnce(json(200, cartOf([line()])));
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
    // Hold the answer to the first change back, so the change is certainly still being made at the second click.
    let release: () => void = () => {};
    fake.holdChanges(new Promise<void>((resolve) => { release = resolve; }));
    const plus = screen.getByRole("button", { name: "Increase quantity of Kiraya Eco Kurta" });
    await user.click(plus);
    await user.click(plus); // while the first change is still waiting
    release();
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
    expect(screen.getByRole("region", { name: "कीमत का विवरण" })).toBeInTheDocument();
    expect(screen.getByLabelText("कूपन कोड")).toBeInTheDocument();
    expect(screen.getByText("35% की छूट")).toBeInTheDocument();
    expect(screen.getByText(/अधिकतम खुदरा मूल्य/, { selector: ".visually-hidden" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Kiraya Eco Kurta को कार्ट से हटाएँ" })).toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations with items, a note and an alert (%s)", async (locale) => {
    fakeBackend([line({ quantity: 3, maxQuantity: 3 }), line({ variantId: 12, title: "Sold Out Tee", stockIssue: "OUT_OF_STOCK", maxQuantity: 0 })]);
    const { container } = await open(locale);
    expect(await axe(container)).toHaveNoViolations();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations with two shipments and an applied coupon (%s)", async (locale) => {
    fakeBackend([line({ quantity: 1 }), line({ variantId: 12, title: "Small Book", sellerId: 9, unitPricePaise: 29900, mrpPaise: 29900, percentOff: 0, quantity: 1 })], {}, "SAVE10");
    const { container } = await open(locale);
    expect(await axe(container)).toHaveNoViolations();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations with a coupon that no longer applies and a coupon error (%s)", async (locale) => {
    fakeBackend([line({ quantity: 1, unitPricePaise: 49900, mrpPaise: 49900, percentOff: 0 })], {}, "FLAT100");
    const user = userEvent.setup();
    const { container } = await open(locale);
    expect(await axe(container)).toHaveNoViolations();
    await user.type(screen.getByRole("textbox"), "NOPE");
    await user.click(screen.getByRole("button", { name: /Apply|लगाएँ/ }));
    await screen.findByRole("alert");
    expect(await axe(container)).toHaveNoViolations();
  });

  it("has no accessibility violations when empty, loading or failed", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, cartOf([])));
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
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(200, cartOf([])));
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
    let release: () => void = () => {};
    fake.holdChanges(new Promise<void>((resolve) => { release = resolve; })); // the first add is certainly still waiting at the second click
    const button = screen.getByRole("button", { name: "Add to cart" });
    await user.click(button);
    await user.click(button);
    release();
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
    spy.mockResolvedValueOnce(json(201, { active: true, csrfToken: "c" })).mockResolvedValueOnce(json(200, cartOf([line()])));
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
