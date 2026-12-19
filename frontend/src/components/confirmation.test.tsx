import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import ConfirmationPage, { generateMetadata } from "@/app/[locale]/orders/[id]/confirmation/page";
import { axe } from "@/test/axe";
import { orderFixture } from "@/test/fixtures";
import { renderWithIntl } from "@/test/render";
import OrderConfirmationView from "./OrderConfirmationView";

vi.mock("next-intl/server", async () => {
  const { messages } = await import("@/test/render");
  return {
    setRequestLocale: vi.fn(),
    getTranslations: async ({ locale, namespace }: { locale: "en" | "hi"; namespace: "Confirmation" }) =>
      (key: string) => (messages[locale][namespace] as Record<string, string>)[key],
  };
});
vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en/orders/x/confirmation",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

afterEach(() => vi.restoreAllMocks());

const ID = "SF-7K3Q-9XM2-4TBD";
const serve = (...answers: Response[]) => {
  const spy = vi.spyOn(globalThis, "fetch");
  answers.forEach((a) => spy.mockResolvedValueOnce(a));
  return spy;
};
const open = async (locale: "en" | "hi" = "en") => {
  const result = renderWithIntl(<OrderConfirmationView orderId={ID} />, locale);
  await waitFor(() => expect(screen.queryByText(/Loading your order|आपका ऑर्डर लोड/)).not.toBeInTheDocument());
  return result;
};

describe("OrderConfirmationView", () => {
  it("shows the order number, status, payment, delivery address, shipments and price details (FR-3.7, FR-4.2)", async () => {
    const spy = serve(json(200, orderFixture()));
    await open();
    expect(String(spy.mock.calls[0][0])).toBe(`/api/v1/orders/${ID}`);
    const heading = await screen.findByRole("heading", { level: 1, name: "Thank you! Your order is placed." });
    await waitFor(() => expect(heading).toHaveFocus());
    expect(screen.getByText(ID)).toBeInTheDocument();
    expect(screen.getByText("Placed on 19 Dec 2026, 4:00 pm")).toBeInTheDocument();
    expect(screen.getByText("Order status: Placed")).toBeInTheDocument();
    expect(screen.getByText("Cash on delivery: pay ₹2,937 when your order arrives.")).toBeInTheDocument();
    const address = screen.getByRole("heading", { name: "Delivery address" }).parentElement as HTMLElement;
    expect(address).toHaveTextContent("Asha Verma");
    expect(address).toHaveTextContent("12 MG Road");
    expect(address).toHaveTextContent("Flat 4B");
    expect(address).toHaveTextContent("Near the post office");
    expect(address).toHaveTextContent("Pune, Maharashtra");
    expect(address).toHaveTextContent("PIN code 411001");
    expect(address).toHaveTextContent("Phone: 9876543210");
    expect(screen.getByText("Items from different sellers are sent separately, each with its own delivery.")).toBeInTheDocument();
    const first = screen.getByRole("heading", { name: "Sold by Sunrise Wholesale" }).parentElement as HTMLElement;
    expect(within(first).getByText("Status: Placed")).toBeInTheDocument();
    expect(within(first).getByText("Free delivery")).toBeInTheDocument();
    expect(within(first).getByText("Returnable within 15 days of delivery")).toBeInTheDocument();
    expect(within(first).getByText("Placed, 19 Dec 2026, 4:00 pm")).toBeInTheDocument();
    const second = screen.getByRole("heading", { name: "Sold by BlueOak" }).parentElement as HTMLElement;
    expect(within(second).getByText("Delivery: ₹40")).toBeInTheDocument();
    expect(within(second).getByText("Not returnable")).toBeInTheDocument();
    expect(screen.getByText("₹2,937", { selector: "dd" })).toBeInTheDocument();
    expect(screen.getByText("−₹1,500")).toBeInTheDocument();
    expect(screen.queryByText(/demonstration payment/)).not.toBeInTheDocument();
  });

  it("describes a prepaid order and the coupon that was used", async () => {
    const base = orderFixture();
    serve(json(200, orderFixture({ payment: { method: "UPI", state: "CAPTURED" }, coupon: { code: "SAVE10", discountPaise: 15000 }, totals: { ...base.totals, couponDiscountPaise: 15000, totalPaise: 278700 } })));
    await open();
    expect(await screen.findByText("Paid by UPI: ₹2,787.")).toBeInTheDocument();
    expect(screen.getByText("This was a demonstration payment; no real money was taken.")).toBeInTheDocument();
    expect(screen.getByText("Coupon SAVE10")).toBeInTheDocument();
  });

  it("uses plain words for every status, and shows an unknown one as it came", async () => {
    const base = orderFixture();
    serve(json(200, orderFixture({ status: "IN_PROGRESS", shipments: [{ ...base.shipments[0], status: "OUT_FOR_DELIVERY" }, { ...base.shipments[1], status: "SOMETHING_NEW" }] })));
    await open();
    expect(await screen.findByText("Order status: In progress")).toBeInTheDocument();
    expect(screen.getByText("Status: Out for delivery")).toBeInTheDocument();
    expect(screen.getByText("Status: SOMETHING_NEW")).toBeInTheDocument();
  });

  it("works with one shipment and no optional address lines", async () => {
    const base = orderFixture();
    serve(json(200, orderFixture({ address: { line1: "12 MG Road", city: "Pune", state: "Maharashtra", pin: "411001" }, shipments: [base.shipments[0]] })));
    await open();
    await screen.findByText(ID);
    expect(screen.queryByText("Items from different sellers are sent separately, each with its own delivery.")).not.toBeInTheDocument();
    expect(screen.queryByText("Flat 4B")).not.toBeInTheDocument();
  });

  it.each(["en", "hi"] as const)("has no accessibility violations in %s", async (locale) => {
    serve(json(200, orderFixture()));
    const { container } = await open(locale);
    await screen.findByText(ID);
    expect(await axe(container)).toHaveNoViolations();
  });

  it("is available in Hindi", async () => {
    serve(json(200, orderFixture()));
    await open("hi");
    expect(await screen.findByRole("heading", { level: 1, name: "धन्यवाद! आपका ऑर्डर हो गया है।" })).toBeInTheDocument();
    expect(screen.getByText("कैश ऑन डिलीवरी: ऑर्डर पहुँचने पर ₹2,937 का भुगतान करें।")).toBeInTheDocument();
    expect(screen.getByText("वापस नहीं किया जा सकता")).toBeInTheDocument();
  });

  it("refuses, the same way, an order that is not this browser's or does not exist (NFR-8b)", async () => {
    serve(json(404, { code: "ORDER_NOT_FOUND", message: "Order not found" }));
    const { container } = await open();
    expect(await screen.findByRole("heading", { level: 1, name: "We could not find this order" })).toBeInTheDocument();
    expect(screen.getByText(/can only be shown in the browser that placed it/)).toBeInTheDocument();
    expect(screen.queryByText("Asha Verma")).not.toBeInTheDocument();
    expect(await axe(container)).toHaveNoViolations();
  });

  it("treats a visitor with no session as not found, without creating a session", async () => {
    const spy = serve(json(401, { code: "SESSION_REQUIRED", message: "A session is required." }));
    await open();
    expect(await screen.findByRole("heading", { level: 1, name: "We could not find this order" })).toBeInTheDocument();
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("offers a retry when the shop cannot be reached, then shows the order", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new TypeError("offline"));
    await open();
    expect(await screen.findByRole("alert")).toHaveTextContent("Your order is safe");
    spy.mockResolvedValueOnce(json(200, orderFixture()));
    await userEvent.setup().click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText(ID)).toBeInTheDocument();
  });
});

describe("the confirmation page", () => {
  it("has a title in each language and reads the order number from the address", async () => {
    expect(await generateMetadata({ params: Promise.resolve({ locale: "en", id: ID }) })).toEqual({ title: "Order placed" });
    expect(await generateMetadata({ params: Promise.resolve({ locale: "hi", id: ID }) })).toEqual({ title: "ऑर्डर हो गया" });
    const spy = serve(json(404, { code: "ORDER_NOT_FOUND", message: "x" }));
    renderWithIntl(await ConfirmationPage({ params: Promise.resolve({ locale: "en", id: encodeURIComponent(ID) }) }));
    await screen.findByRole("heading", { name: "We could not find this order" });
    expect(String(spy.mock.calls[0][0])).toBe(`/api/v1/orders/${ID}`);
  });
});
