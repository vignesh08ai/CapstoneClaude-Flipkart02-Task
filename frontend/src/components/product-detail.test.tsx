import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { axe } from "@/test/axe";
import { productDetail, variant } from "@/test/fixtures";
import { renderWithIntl } from "@/test/render";
import ProductDetailView from "./ProductDetailView";

vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  usePathname: () => "/en/products/1",
  useParams: () => ({ locale: "en" }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

const view = (props: Partial<React.ComponentProps<typeof ProductDetailView>> = {}, locale: "en" | "hi" = "en") =>
  renderWithIntl(<ProductDetailView product={productDetail()} productId={1} {...props} />, locale);

describe("ProductDetailView", () => {
  it("shows title, brand, seller, pictures, rating, specifications and description (FR-1.4)", () => {
    view();
    expect(screen.getByRole("heading", { level: 1, name: "Kiraya Eco Kurta" })).toBeInTheDocument();
    expect(screen.getByText(/Brand: Kiraya/)).toBeInTheDocument();
    expect(screen.getAllByText(/Sunrise Wholesale/).length).toBeGreaterThan(0);
    expect(screen.getByRole("img", { name: "Front view" })).toBeInTheDocument();
    // a picture with no description falls back to the product title
    expect(screen.getAllByRole("img", { name: "Kiraya Eco Kurta" })).toHaveLength(1);
    expect(screen.getByText("Rated 3.4 out of 5, 111 ratings")).toBeInTheDocument();
    const specs = screen.getByRole("heading", { name: "Key specifications" }).parentElement!;
    expect(within(specs).getByText("Fabric")).toBeInTheDocument();
    expect(within(specs).getByText("Linen")).toBeInTheDocument();
    expect(screen.getByText("Made for everyday use.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Fashion" })).toHaveAttribute("href", "/en/search?category=fashion");
  });

  it("shows the default variant: the cheapest one in stock, with price, M.R.P., discount and stock", () => {
    view();
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
    expect(screen.getByText("₹1,999")).toBeInTheDocument();
    expect(screen.getByText("35% off")).toBeInTheDocument();
    expect(screen.getByText("In stock")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "M, Blue" })).toHaveAttribute("aria-current", "true");
  });

  it("switches price, discount and stock when another variant is chosen (FR-1.5)", () => {
    view({ variantId: 12 });
    expect(screen.getByText("₹1,499.50")).toBeInTheDocument();
    expect(screen.queryByText("₹1,299")).not.toBeInTheDocument();
    expect(screen.queryByText(/% off/)).not.toBeInTheDocument(); // price equals M.R.P.
    expect(screen.getByText("Only a few left")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "L, Red" })).toHaveAttribute("aria-current", "true");
    expect(screen.getByRole("link", { name: "M, Blue" })).not.toHaveAttribute("aria-current");
  });

  it("makes each variant a plain link carrying its id in the address, so it works without JavaScript", () => {
    view();
    expect(screen.getByRole("link", { name: "L, Red" })).toHaveAttribute("href", "/en/products/1?variant=12");
  });

  it("marks a sold-out variant and offers a disabled Add to cart with the reason (FR-1.6)", () => {
    view({ variantId: 13 });
    expect(screen.getByText("₹1,599")).toBeInTheDocument();
    expect(screen.getByText("20% off")).toBeInTheDocument();
    // In the stock line and next to the variant's own link.
    expect(screen.getAllByText(/Out of stock/).length).toBe(2);
    const button = screen.getByRole("button", { name: "Add to cart" });
    expect(button).toBeDisabled();
    expect(button).toHaveAccessibleDescription(/out of stock, so it cannot be added to the cart/);
  });

  it("marks sold-out variants in the chooser even when they are not selected", () => {
    view();
    expect(screen.getByRole("link", { name: /XL, Red.*Out of stock/ })).toBeInTheDocument();
  });

  it("enables Add to cart for an in-stock variant (FR-2.1)", () => {
    view();
    expect(screen.getByRole("button", { name: "Add to cart" })).toBeEnabled();
  });

  it("keeps Add to cart disabled for a sold-out variant and says why (FR-1.6)", () => {
    view({ variantId: 13 });
    expect(screen.getByRole("button", { name: "Add to cart" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Add to cart" })).toHaveAccessibleDescription(/cannot be added to the cart/);
  });

  it("uses the default variant when the requested one is not this product's", () => {
    view({ variantId: 999 });
    expect(screen.getByRole("link", { name: "M, Blue" })).toHaveAttribute("aria-current", "true");
  });

  it("falls back to the first variant when every variant is sold out", () => {
    view({ product: productDetail({ variants: [variant({ id: 1, inStock: false }), variant({ id: 2, inStock: false })] }) });
    expect(screen.getByRole("button", { name: "Add to cart" })).toBeDisabled();
    expect(screen.getAllByText(/Out of stock/).length).toBeGreaterThan(0);
  });

  it("shows no chooser for a product sold in one form (no size or colour)", () => {
    view({ product: productDetail({ variants: [variant({ size: null, colour: null })] }) });
    expect(screen.queryByRole("heading", { name: "Choose a variant" })).not.toBeInTheDocument();
    expect(screen.getByText("₹1,299")).toBeInTheDocument();
  });

  it("labels a variant with only a size or only a colour", () => {
    view({ product: productDetail({ variants: [variant({ id: 1, size: "M", colour: null }), variant({ id: 2, size: null, colour: "Green" })] }) });
    expect(screen.getByRole("link", { name: "M" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Green" })).toBeInTheDocument();
  });

  it("handles a product with no variants without failing", () => {
    view({ product: productDetail({ variants: [] }) });
    expect(screen.getByText("Out of stock")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add to cart" })).not.toBeInTheDocument();
  });

  it("shows the return window, or Not returnable when the window is 0 days (FR-5.3)", () => {
    const { unmount } = view();
    expect(screen.getByText("Returnable within 15 days of delivery")).toBeInTheDocument();
    unmount();
    view({ product: productDetail({ returnable: false, returnWindowDays: 0 }) });
    expect(screen.getByText("Not returnable")).toBeInTheDocument();
    expect(screen.queryByText(/Returnable within/)).not.toBeInTheDocument();
  });

  it("says '1 day' for a one-day window", () => {
    view({ product: productDetail({ returnWindowDays: 1 }) });
    expect(screen.getByText("Returnable within 1 day of delivery")).toBeInTheDocument();
  });

  describe("pictures follow the chosen variant (FR-1.5)", () => {
    const img = (name: string, variantId: number | null) => ({
      url: `https://placehold.co/600x600/png?text=${name}`,
      alt: `${name} picture`,
      variantId,
    });
    const product = () =>
      productDetail({
        images: [img("Shared1", null), img("Shared2", null), img("Blue1", 11), img("Blue2", 11), img("Red1", 12)],
      });
    const shown = () => screen.getAllByRole("img").map((i) => i.getAttribute("alt"));

    it("shows the chosen variant's own pictures and no one else's", () => {
      const { unmount } = view({ product: product(), variantId: 12 });
      expect(shown()).toEqual(["Red1 picture"]);
      unmount();
      view({ product: product(), variantId: 11 });
      expect(shown()).toEqual(["Blue1 picture", "Blue2 picture"]);
    });

    it("shows the default variant's pictures when none is chosen", () => {
      view({ product: product() });
      expect(shown()).toEqual(["Blue1 picture", "Blue2 picture"]);
    });

    it("falls back to the shared pictures when the variant has none of its own", () => {
      view({ product: product(), variantId: 13 });
      expect(shown()).toEqual(["Shared1 picture", "Shared2 picture"]);
    });

    it("treats pictures from an API that does not send variantId as shared", () => {
      view({ product: productDetail(), variantId: 12 });
      expect(shown()).toEqual(["Front view", "Kiraya Eco Kurta"]);
    });

    it("shows the placeholder when the variant has none and nothing is shared", () => {
      view({ product: productDetail({ images: [img("Blue1", 11)] }), variantId: 12 });
      expect(screen.queryByRole("img")).not.toBeInTheDocument();
      expect(screen.getByText("No image")).toBeInTheDocument();
    });

    it("has no accessibility violations for a variant's pictures, in Hindi too", async () => {
      const { container } = view({ product: product(), variantId: 11 }, "hi");
      expect(await axe(container)).toHaveNoViolations();
    });
  });

  it("shows a placeholder when the product has no usable picture", () => {
    view({ product: productDetail({ images: [{ url: "https://evil.example/a.png", alt: "x" }] }) });
    expect(screen.queryByRole("img")).not.toBeInTheDocument();
    expect(screen.getByText("No image")).toBeInTheDocument();
  });

  it("leaves out empty description, specifications and ratings", () => {
    view({ product: productDetail({ description: null, specs: [], ratingCount: 0, avgRating: 0 }) });
    expect(screen.queryByRole("heading", { name: "About this product" })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Key specifications" })).not.toBeInTheDocument();
    expect(screen.getByText("No ratings yet")).toBeInTheDocument();
  });

  it("shows markup in any product text as plain text, never as HTML", () => {
    const attack = '<img src=x onerror="alert(1)"><script>alert(2)</script>';
    const { container } = view({
      product: productDetail({
        title: attack, description: attack, brand: attack, seller: { id: 1, name: attack },
        specs: [{ name: attack, value: attack }], images: [], category: { slug: "fashion", name: attack },
      }),
    });
    expect(container.querySelector("script")).toBeNull();
    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByRole("heading", { level: 1 })).toHaveTextContent(attack);
  });

  it("shows a plain-language error, with a retry link that keeps the variant, when there is no product", () => {
    view({ product: undefined, productId: 7, variantId: 3 });
    expect(screen.getByRole("alert")).toHaveTextContent("We could not load this product");
    expect(screen.getByRole("link", { name: "Try again" })).toHaveAttribute("href", "/en/products/7?variant=3");
  });

  it("retries without a variant when none was chosen", () => {
    view({ product: undefined, productId: 7 });
    expect(screen.getByRole("link", { name: "Try again" })).toHaveAttribute("href", "/en/products/7");
  });

  it("is written in Hindi with Hindi money formatting", () => {
    view({ variantId: 13 }, "hi");
    expect(screen.getByRole("heading", { name: "विक्रेता" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "कार्ट में जोड़ें" })).toBeDisabled();
    expect(screen.getByText("20% की छूट")).toBeInTheDocument();
    expect(screen.getByText("₹1,599")).toBeInTheDocument();
    expect(screen.getAllByText(/स्टॉक में नहीं है/).length).toBeGreaterThanOrEqual(2);
    expect(screen.getByRole("link", { name: "L, Red" })).toHaveAttribute("href", "/hi/products/1?variant=12");
  });

  it("says Not returnable in Hindi", () => {
    view({ product: productDetail({ returnable: false, returnWindowDays: 0 }) }, "hi");
    expect(screen.getByText("वापस नहीं किया जा सकता")).toBeInTheDocument();
  });

  it.each([
    ["in stock", {}],
    ["sold out", { variantId: 13 }],
    ["no product", { product: undefined }],
  ] as const)("has no accessibility violations (%s)", async (_n, props) => {
    const { container } = view(props);
    expect(await axe(container)).toHaveNoViolations();
  });

  it("has no accessibility violations in Hindi", async () => {
    const { container } = view({}, "hi");
    expect(await axe(container)).toHaveNoViolations();
  });
});
