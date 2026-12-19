import type { ProductDetail, ProductVariant } from "@/lib/catalogue";

export const variant = (over: Partial<ProductVariant> = {}): ProductVariant => ({
  id: 11, sku: "P0001-M-BLU", size: "M", colour: "Blue", pricePaise: 129900, mrpPaise: 199900, discountPercent: 35,
  inStock: true, lowStock: false, ...over,
});

/** The same shape as GET /api/v1/products/{id}: three variants, cheapest first, the last one sold out. */
export const productDetail = (over: Partial<ProductDetail> = {}): ProductDetail => ({
  id: 1,
  title: "Kiraya Eco Kurta",
  description: "Made for everyday use.",
  brand: "Kiraya",
  category: { slug: "fashion", name: "Fashion" },
  seller: { id: 5, name: "Sunrise Wholesale" },
  specs: [{ name: "Fabric", value: "Linen" }, { name: "Fit", value: "Relaxed" }],
  avgRating: 3.44,
  ratingCount: 111,
  returnWindowDays: 15,
  returnable: true,
  images: [
    { url: "https://placehold.co/600x600/png?text=One", alt: "Front view" },
    { url: "https://placehold.co/600x600/png?text=Two", alt: "" },
  ],
  variants: [
    variant({ id: 11 }),
    variant({ id: 12, size: "L", colour: "Red", pricePaise: 149950, mrpPaise: 149950, discountPercent: 0, lowStock: true }),
    variant({ id: 13, size: "XL", colour: "Red", pricePaise: 159900, mrpPaise: 199900, discountPercent: 20, inStock: false }),
  ],
  ...over,
});
