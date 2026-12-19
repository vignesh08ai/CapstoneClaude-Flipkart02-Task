import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import CheckoutPage, { generateMetadata } from "@/app/[locale]/checkout/page";
import type { Cart } from "@/lib/cart";
import { resetSessionCache } from "@/lib/session";
import { axe } from "@/test/axe";
import { cartFixture, orderFixture } from "@/test/fixtures";
import { renderWithIntl } from "@/test/render";
import CheckoutView from "./CheckoutView";

const push = vi.hoisted(() => vi.fn());
vi.mock("next-intl/server", async () => {
  const { messages } = await import("@/test/render");
  return {
    setRequestLocale: vi.fn(),
    getTranslations: async ({ locale, namespace }: { locale: "en" | "hi"; namespace: "Checkout" }) =>
      (key: string) => (messages[locale][namespace] as Record<string, string>)[key],
  };
});
vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en/checkout",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push, replace: vi.fn(), prefetch: vi.fn() }),
}));

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const refusal = (status: number, code: string, extra: Record<string, unknown> = {}) => json(status, { code, message: code, ...extra });

interface Sent {
  key: string;
  csrf: string;
  url: string;
  body: Record<string, unknown> & { payment: { method: string; token?: string }; contact: Record<string, string>; address: Record<string, string>; expectedTotalPaise: number };
}

/** A stand-in for the backend: the cart as the server prices it, and a queue of answers to POST /api/v1/orders. */
function backend(options: { cart?: Cart; answers?: (() => Response | Promise<Response>)[]; cartAnswers?: Cart[] } = {}) {
  let cart = options.cart ?? cartFixture();
  const cartAnswers = [...(options.cartAnswers ?? [])];
  const answers = [...(options.answers ?? [() => json(201, orderFixture())])];
  const sent: Sent[] = [];
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    if (url === "/api/v1/session") return json(201, { active: true, csrfToken: "csrf-1" });
    if (url.startsWith("/api/v1/cart") && method === "GET") {
      if (cartAnswers.length > 0) cart = cartAnswers.shift()!;
      return json(200, cart);
    }
    if (url.startsWith("/api/v1/orders") && method === "POST") {
      const headers = init?.headers as Record<string, string>;
      sent.push({ key: headers["Idempotency-Key"], csrf: headers["X-CSRF-Token"], url, body: JSON.parse(String(init?.body)) });
      const next = answers.length > 1 ? answers.shift()! : answers[0];
      return next();
    }
    throw new Error(`unexpected request ${method} ${url}`);
  });
  return { sent, setCart: (c: Cart) => (cart = c) };
}

beforeEach(() => {
  resetSessionCache();
  push.mockClear();
});
afterEach(() => vi.restoreAllMocks());

const open = async (locale: "en" | "hi" = "en") => {
  const result = renderWithIntl(<CheckoutView />, locale);
  await waitFor(() => expect(screen.queryByText(/Loading your checkout|आपका चेकआउट लोड/)).not.toBeInTheDocument());
  return result;
};

const LABELS = {
  name: /^Full name/, phone: /^Mobile number/, email: /^Email address/, line1: /^Address line 1/, line2: /^Address line 2/,
  landmark: /^Landmark/, city: /^City/, state: /^State/, pin: /^PIN code/,
};

async function fill(user: ReturnType<typeof userEvent.setup>, over: Partial<Record<keyof typeof LABELS, string>> = {}) {
  const v = { name: "Asha Verma", phone: "98765 43210", email: "asha@example.in", line1: "12 MG Road", line2: "Flat 4B", landmark: "", city: "Pune", state: "Maharashtra", pin: "411001", ...over };
  for (const [field, value] of Object.entries(v)) {
    const input = screen.getByLabelText(LABELS[field as keyof typeof LABELS]);
    await user.clear(input);
    if (value) await user.type(input, value);
  }
}

const placeButton = () => screen.getByRole("button", { name: /Place order|Placing your order|ऑर्डर करें|आपका ऑर्डर दिया जा रहा है/ });

describe("CheckoutView: the screen", () => {
  it("shows a loading message, then the form with a label for every field, three payment choices and the order summary", async () => {
    backend();
    renderWithIntl(<CheckoutView />);
    expect(screen.getByText("Loading your checkout…")).toBeInTheDocument();
    expect(await screen.findByRole("heading", { level: 1, name: "Checkout" })).toBeInTheDocument();
    await screen.findByLabelText(LABELS.name);
    for (const label of Object.values(LABELS)) expect(screen.getByLabelText(label)).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "UPI" })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "Credit or debit card" })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "Cash on delivery" })).toBeChecked();
    // the summary is the server's: two shipments, delivery per seller, total
    expect(screen.getByRole("heading", { name: "Sold by Sunrise Wholesale" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Sold by BlueOak" })).toBeInTheDocument();
    expect(screen.getByText("Kiraya Eco Kurta, quantity 2")).toBeInTheDocument();
    expect(screen.getByText("₹2,937")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to cart" })).toHaveAttribute("href", "/en/cart");
  });

  it("asks for no card number, expiry or CVV anywhere", async () => {
    backend();
    await open();
    await userEvent.setup().click(screen.getByRole("radio", { name: "Credit or debit card" }));
    expect(screen.queryByLabelText(/card number|CVV|expiry|UPI ID/i)).not.toBeInTheDocument();
    expect(screen.getByText("No card number is asked for or stored.")).toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations in %s, empty and with errors showing", async (locale) => {
    backend();
    const { container } = await open(locale);
    expect(await axe(container)).toHaveNoViolations();
    await userEvent.setup().click(placeButton());
    expect(await axe(container)).toHaveNoViolations();
  });

  it("is available in Hindi", async () => {
    backend();
    await open("hi");
    expect(screen.getByRole("heading", { level: 1, name: "चेकआउट" })).toBeInTheDocument();
    expect(screen.getByLabelText(/^पिन कोड/)).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "कैश ऑन डिलीवरी" })).toBeInTheDocument();
    expect(screen.getByText("₹2,937")).toBeInTheDocument();
  });

  it("tells a visitor with an empty cart so, and offers shopping", async () => {
    backend({ cart: cartFixture({ items: [], itemCount: 0, shipments: [], totals: { ...cartFixture().totals, grandTotalPaise: 0 } }) });
    await open();
    expect(screen.getByRole("heading", { name: "Your cart is empty" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Continue shopping" })).toHaveAttribute("href", "/en/search");
    expect(screen.queryByRole("button", { name: "Place order" })).not.toBeInTheDocument();
  });

  it("shows a plain message with a retry when the cart cannot be loaded", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));
    renderWithIntl(<CheckoutView />);
    expect(await screen.findByRole("alert")).toHaveTextContent("We could not load your checkout");
    spy.mockReset();
    backend();
    await userEvent.setup().click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByLabelText(LABELS.name)).toBeInTheDocument();
  });

  it("says when an applied coupon takes nothing off, without adding it to the total", async () => {
    const base = cartFixture();
    backend({ cart: { ...base, coupon: { code: "FLAT100", applied: false, discountPaise: 0, minOrderPaise: 99900, problem: { code: "COUPON_MIN_ORDER_NOT_MET", message: "x" } } } });
    await open();
    expect(screen.getByText(/Coupon FLAT100 is not applied/)).toBeInTheDocument();
  });

  it("shows an applied coupon as a deduction", async () => {
    const base = cartFixture();
    backend({ cart: { ...base, coupon: { code: "SAVE10", applied: true, discountPaise: 15000, minOrderPaise: 0 }, totals: { ...base.totals, couponDiscountPaise: 15000, grandTotalPaise: 278700 } } });
    await open();
    expect(screen.getByText("Coupon SAVE10")).toBeInTheDocument();
    expect(screen.getByText("−₹150")).toBeInTheDocument();
    expect(screen.getByText("₹2,787")).toBeInTheDocument();
  });
});

describe("CheckoutView: checking the form", () => {
  it("marks every wrong field inline, in words, moves the cursor to the first, and sends nothing", async () => {
    const stand = backend();
    const user = userEvent.setup();
    await open();
    await fill(user, { name: "", phone: "58765", email: "asha@example", line1: "", city: "", state: "", pin: "011001" });
    await user.click(placeButton());

    const name = screen.getByLabelText(LABELS.name);
    expect(name).toHaveFocus();
    expect(name).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByText("Full name is required.")).toBeInTheDocument();
    expect(screen.getByText("Enter a 10-digit Indian mobile number starting with 6, 7, 8 or 9.")).toBeInTheDocument();
    expect(screen.getByText("Enter a valid email address, for example name@example.com.")).toBeInTheDocument();
    expect(screen.getByText("Enter a 6-digit PIN code that does not start with 0.")).toBeInTheDocument();
    expect(screen.getByLabelText(LABELS.pin)).toHaveAccessibleDescription(/6 digits, not starting with 0.*PIN code that does not start with 0/);
    expect(stand.sent).toHaveLength(0);
    expect(screen.getByRole("status")).toHaveTextContent("7 fields need your attention");
  });

  it.each([
    ["411001", true], ["011001", false], ["41100", false], ["41100a", false],
  ])("PIN code %s is %s", async (pin, ok) => {
    const stand = backend();
    const user = userEvent.setup();
    await open();
    await fill(user, { pin });
    await user.click(placeButton());
    if (ok) await waitFor(() => expect(stand.sent).toHaveLength(1));
    else {
      expect(screen.getByText("Enter a 6-digit PIN code that does not start with 0.")).toBeInTheDocument();
      expect(stand.sent).toHaveLength(0);
    }
  });

  it("clears a field's message as soon as it is fixed", async () => {
    backend();
    const user = userEvent.setup();
    await open();
    await fill(user, { pin: "0" });
    await user.click(placeButton());
    expect(screen.getByText("Enter a 6-digit PIN code that does not start with 0.")).toBeInTheDocument();
    await user.clear(screen.getByLabelText(LABELS.pin));
    await user.type(screen.getByLabelText(LABELS.pin), "411001");
    expect(screen.queryByText("Enter a 6-digit PIN code that does not start with 0.")).not.toBeInTheDocument();
    expect(screen.getByLabelText(LABELS.pin)).not.toHaveAttribute("aria-invalid");
  });

  it("says in Hindi too", async () => {
    backend();
    const user = userEvent.setup();
    await open("hi");
    await user.click(placeButton());
    expect(screen.getAllByText(/ज़रूरी है/).length).toBeGreaterThan(3);
    expect(screen.getByText("पिन कोड ज़रूरी है।")).toBeInTheDocument();
  });
});

describe("CheckoutView: placing the order", () => {
  it("sends the details, the total that was shown and one Idempotency-Key, then goes to the confirmation", async () => {
    const stand = backend();
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());

    await waitFor(() => expect(push).toHaveBeenCalledWith("/en/orders/SF-7K3Q-9XM2-4TBD/confirmation"));
    expect(stand.sent).toHaveLength(1);
    const [call] = stand.sent;
    expect(call.url).toBe("/api/v1/orders?lang=en");
    expect(call.key).toMatch(/^[0-9a-f]{32}$/);
    expect(call.csrf).toBe("csrf-1");
    expect(call.body).toEqual({
      expectedTotalPaise: 293700,
      contact: { name: "Asha Verma", phone: "9876543210", email: "asha@example.in" },
      address: { line1: "12 MG Road", line2: "Flat 4B", city: "Pune", state: "Maharashtra", pin: "411001" },
      payment: { method: "COD" },
    });
  });

  it("sends the chosen demonstration outcome as the token for card and UPI, and none for cash on delivery", async () => {
    const stand = backend({ answers: [() => json(201, orderFixture())] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(screen.getByRole("radio", { name: "UPI" }));
    expect(screen.getByText(/This is a demonstration. No real payment is taken/)).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText("Demonstration payment result"), "tok_declined");
    await user.click(placeButton());
    await waitFor(() => expect(stand.sent).toHaveLength(1));
    expect(stand.sent[0].body.payment).toEqual({ method: "UPI", token: "tok_declined" });
  });

  it("ignores a second click while the first order is being placed: one request, one key", async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    const stand = backend({ answers: [async () => { await gate; return json(201, orderFixture()); }] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    await user.click(placeButton());
    await user.dblClick(placeButton());
    expect(placeButton()).toHaveAttribute("aria-disabled", "true");
    expect(placeButton()).toHaveTextContent("Placing your order…");
    expect(screen.getByRole("status")).toHaveTextContent("Placing your order. Please wait.");
    expect(stand.sent).toHaveLength(1);
    await act(async () => release());
    await waitFor(() => expect(push).toHaveBeenCalledTimes(1));
    expect(stand.sent).toHaveLength(1);
  });

  it("keeps the form filled and reuses the SAME Idempotency-Key when the same attempt is retried after a payment failure", async () => {
    const stand = backend({ answers: [() => refusal(402, "PAYMENT_DECLINED"), () => json(201, orderFixture())] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(screen.getByRole("radio", { name: "Credit or debit card" }));
    await user.selectOptions(screen.getByLabelText("Demonstration payment result"), "tok_declined");
    await user.click(placeButton());

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Your order was not placed");
    expect(alert).toHaveTextContent("Your bank declined the payment. You have not been charged. Try again or choose another payment method.");
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText(LABELS.name)).toHaveValue("Asha Verma");

    await user.click(placeButton());
    await waitFor(() => expect(push).toHaveBeenCalled());
    expect(stand.sent).toHaveLength(2);
    expect(stand.sent[1].key).toBe(stand.sent[0].key);
  });

  it("uses a NEW key when the payment method is changed after a failure", async () => {
    const stand = backend({ answers: [() => refusal(402, "PAYMENT_TIMEOUT"), () => json(201, orderFixture())] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(screen.getByRole("radio", { name: "UPI" }));
    await user.selectOptions(screen.getByLabelText("Demonstration payment result"), "tok_timeout");
    await user.click(placeButton());
    expect(await screen.findByText(/did not answer in time/)).toBeInTheDocument();

    await user.click(screen.getByRole("radio", { name: "Cash on delivery" }));
    await user.click(placeButton());
    await waitFor(() => expect(push).toHaveBeenCalled());
    expect(stand.sent[1].body.payment).toEqual({ method: "COD" });
    expect(stand.sent[1].key).not.toBe(stand.sent[0].key);
  });

  it.each([
    ["PAYMENT_DECLINED", "Your bank declined the payment."],
    ["PAYMENT_INSUFFICIENT_FUNDS", "the balance is too low"],
    ["PAYMENT_TIMEOUT", "did not answer in time"],
  ])("explains %s plainly and says nothing was charged", async (code, words) => {
    backend({ answers: [() => refusal(402, code)] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(words);
    expect(alert).toHaveTextContent("You have not been charged");
    expect(push).not.toHaveBeenCalled();
  });

  it("after a price change shows the new total, reloads the cart, and the next attempt carries the new total and a new key", async () => {
    const cheaper = cartFixture();
    const dearer = { ...cheaper, totals: { ...cheaper.totals, grandTotalPaise: 298700 } };
    const stand = backend({
      answers: [() => refusal(409, "PRICE_CHANGED", { details: { expectedTotalPaise: 293700, currentTotalPaise: 298700 } }), () => json(201, orderFixture())],
      cartAnswers: [cheaper, dearer],
    });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    expect(await screen.findByText(/The new total to pay is ₹2,987/)).toBeInTheDocument();
    expect(await screen.findByText("₹2,987", { selector: "dd" })).toBeInTheDocument();

    await user.click(placeButton());
    await waitFor(() => expect(push).toHaveBeenCalled());
    expect(stand.sent[1].body.expectedTotalPaise).toBe(298700);
    expect(stand.sent[1].key).not.toBe(stand.sent[0].key);
  });

  it("copes with a price change that came without an amount", async () => {
    backend({ answers: [() => refusal(409, "PRICE_CHANGED")] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    expect(await screen.findByText(/Check the new total below/)).toBeInTheDocument();
  });

  it("when stock ran short lists each line, shows the adjusted cart, and nothing is ordered", async () => {
    const adjusted = cartFixture({ items: [cartFixture().items[1]], itemCount: 1, shipments: [cartFixture().shipments[1]], totals: { ...cartFixture().totals, grandTotalPaise: 33900 } });
    backend({
      answers: [() => refusal(409, "INSUFFICIENT_STOCK", { details: { cartAdjusted: true, lines: [
        { variantId: 11, title: "Kiraya Eco Kurta", requested: 2, available: 0, action: "REMOVED" },
        { variantId: 21, title: "Lighthouse Press Novel", requested: 3, available: 1, action: "REDUCED" },
      ] } })],
      cartAnswers: [cartFixture(), adjusted],
    });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("We updated your cart. Nothing was ordered and you have not been charged.");
    expect(within(alert).getByText("Kiraya Eco Kurta: sold out. It was removed from your cart.")).toBeInTheDocument();
    expect(within(alert).getByText("Lighthouse Press Novel: you wanted 3, only 1 left. Your cart now has 1.")).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText("Kiraya Eco Kurta, quantity 2")).not.toBeInTheDocument());
    expect(push).not.toHaveBeenCalled();
  });

  it("when the cart was emptied by a stock refusal, says so and offers shopping", async () => {
    const empty = cartFixture({ items: [], itemCount: 0, shipments: [], totals: { ...cartFixture().totals, grandTotalPaise: 0 } });
    backend({
      answers: [() => refusal(409, "INSUFFICIENT_STOCK", { details: { lines: [{ variantId: 11, title: "Kiraya Eco Kurta", requested: 2, available: 0, action: "REMOVED" }] } })],
      cartAnswers: [cartFixture(), empty],
    });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    expect(await screen.findByRole("heading", { name: "Your cart is empty" })).toBeInTheDocument();
  });

  it.each([
    ["COUPON_EXPIRED", "it has expired."],
    ["COUPON_NOT_YET_VALID", "it is not valid yet."],
    ["COUPON_USAGE_LIMIT_REACHED", "used the maximum number of times"],
    ["COUPON_MIN_ORDER_NOT_MET", "below its minimum order value"],
    ["COUPON_SOMETHING_NEW", "not valid for this order"],
  ])("a coupon refusal (%s) names the coupon, gives the reason and links to the cart", async (code, words) => {
    const base = cartFixture();
    backend({ cart: { ...base, coupon: { code: "SAVE10", applied: true, discountPaise: 0, minOrderPaise: 0 } }, answers: [() => refusal(422, code)] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Your coupon SAVE10 cannot be used any more");
    expect(alert).toHaveTextContent(words);
    expect(within(alert).getByRole("link", { name: "Go to your cart" })).toHaveAttribute("href", "/en/cart");
  });

  it("marks the fields the server refused", async () => {
    backend({ answers: [() => refusal(400, "VALIDATION_FAILED", { fieldErrors: [{ field: "address.pin", message: "must be a 6-digit PIN code" }, { field: "contact.name", message: "must not be blank" }] })] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    expect(await screen.findByRole("alert")).toHaveTextContent("2 fields need your attention");
    expect(screen.getByLabelText(LABELS.pin)).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText(LABELS.name)).toHaveAttribute("aria-invalid", "true");
  });

  it.each([
    [() => refusal(422, "CART_EMPTY"), "Your cart is empty, so there is nothing to order."],
    [() => refusal(429, "RATE_LIMITED"), "Too many attempts from your connection."],
    [() => refusal(401, "SESSION_REQUIRED"), "Your session has ended."],
    [() => refusal(500, "ORDER_NOT_SAVED"), "Something went wrong and we cannot tell whether your order was placed."],
  ])("explains other refusals plainly (%#)", async (answer, words) => {
    backend({ answers: [answer] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    expect(await screen.findByRole("alert")).toHaveTextContent(words);
  });

  it("when the shop cannot be reached, says the order may or may not exist and retries the same attempt with the same key", async () => {
    const stand = backend({ answers: [() => { throw new TypeError("offline"); }, () => json(201, orderFixture())] });
    const user = userEvent.setup();
    await open();
    await fill(user);
    await user.click(placeButton());
    expect(await screen.findByRole("alert")).toHaveTextContent("so you will not be charged twice");
    await user.click(placeButton());
    await waitFor(() => expect(push).toHaveBeenCalled());
    expect(stand.sent[1].key).toBe(stand.sent[0].key);
  });
});

describe("the checkout page", () => {
  it("has a tab title in each language and renders the checkout", async () => {
    expect(await generateMetadata({ params: Promise.resolve({ locale: "en" }) })).toEqual({ title: "Checkout" });
    expect(await generateMetadata({ params: Promise.resolve({ locale: "hi" }) })).toEqual({ title: "चेकआउट" });
    backend();
    const page = await CheckoutPage({ params: Promise.resolve({ locale: "en" }) });
    renderWithIntl(page);
    expect(await screen.findByRole("heading", { level: 1, name: "Checkout" })).toBeInTheDocument();
  });
});
