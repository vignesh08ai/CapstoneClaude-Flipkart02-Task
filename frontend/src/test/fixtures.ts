import type { Cart, CartLine } from "@/lib/cart";
import type { ProductDetail, ProductSummary, ProductVariant } from "@/lib/catalogue";
import type { Order } from "@/lib/orders";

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

// ---- checkout, orders and the home page (T25) ----

export const productSummary = (over: Partial<ProductSummary> = {}): ProductSummary => ({
  id: 1,
  title: "Kiraya Eco Kurta",
  brand: "Kiraya",
  categorySlug: "fashion",
  imageUrl: "https://placehold.co/600x600/png?text=Kurta",
  pricePaise: 129900,
  maxPricePaise: 129900,
  mrpPaise: 199900,
  discountPercent: 35,
  avgRating: 4.4,
  ratingCount: 111,
  inStock: true,
  returnable: true,
  ...over,
});

/** A cart of two lines from two sellers, priced as the server would: 2 x Rs 1,299 (Sunrise Wholesale) and 1 x Rs 299 (BlueOak, Rs 40 delivery). */
export const cartFixture = (over: Partial<Cart> = {}): Cart => {
  const kurta: CartLine = {
    variantId: 11, productId: 1, title: "Kiraya Eco Kurta", sku: "K-M", size: "M", colour: "Blue", unitPricePaise: 129900,
    mrpPaise: 199900, percentOff: 35, quantity: 2, linePricePaise: 259800, lineMrpPaise: 399800, couponSharePaise: 0, sellerId: 5, maxQuantity: 10,
  };
  const novel: CartLine = {
    variantId: 21, productId: 2, title: "Lighthouse Press Novel", sku: "N-PB", size: "Paperback", unitPricePaise: 29900, mrpPaise: 39900,
    percentOff: 25, quantity: 1, linePricePaise: 29900, lineMrpPaise: 39900, couponSharePaise: 0, sellerId: 6, maxQuantity: 10,
  };
  return {
    items: [kurta, novel],
    itemCount: 3,
    maxQuantityPerLine: 10,
    shipments: [
      { sellerId: 5, sellerName: "Sunrise Wholesale", variantIds: [11], itemsValuePaise: 259800, couponSharePaise: 0, valueAfterDiscountsPaise: 259800, deliveryChargePaise: 0, freeDelivery: true, freeDeliveryRemainingPaise: 0, totalPaise: 259800 },
      { sellerId: 6, sellerName: "BlueOak", variantIds: [21], itemsValuePaise: 29900, couponSharePaise: 0, valueAfterDiscountsPaise: 29900, deliveryChargePaise: 4000, freeDelivery: false, freeDeliveryRemainingPaise: 20100, totalPaise: 33900 },
    ],
    totals: { mrpTotalPaise: 439700, itemsValuePaise: 289700, productDiscountPaise: 150000, couponDiscountPaise: 0, deliveryPaise: 4000, grandTotalPaise: 293700 },
    ...over,
  };
};

/** The order the server returns for {@link cartFixture} paid by cash on delivery. */
export const orderFixture = (over: Partial<Order> = {}): Order => ({
  orderId: "SF-7K3Q-9XM2-4TBD",
  placedAt: "2026-12-19T10:30:00Z",
  status: "PLACED",
  contact: { name: "Asha Verma", phone: "9876543210", email: "asha@example.in" },
  address: { line1: "12 MG Road", line2: "Flat 4B", landmark: "Near the post office", city: "Pune", state: "Maharashtra", pin: "411001" },
  payment: { method: "COD", state: "PENDING" },
  shipments: [
    {
      sellerId: 5, sellerName: "Sunrise Wholesale", status: "PLACED", itemsValuePaise: 259800, couponSharePaise: 0, deliveryChargePaise: 0, totalPaise: 259800,
      lines: [{ variantId: 11, productId: 1, title: "Kiraya Eco Kurta", sku: "K-M", size: "M", colour: "Blue", imageUrl: "https://placehold.co/600x600/png?text=One", quantity: 2, unitPricePaise: 129900, mrpPaise: 199900, linePricePaise: 259800, couponSharePaise: 0, returnWindowDays: 15 }],
      events: [{ status: "PLACED", at: "2026-12-19T10:30:00Z" }],
    },
    {
      sellerId: 6, sellerName: "BlueOak", status: "PLACED", itemsValuePaise: 29900, couponSharePaise: 0, deliveryChargePaise: 4000, totalPaise: 33900,
      lines: [{ variantId: 21, productId: 2, title: "Lighthouse Press Novel", sku: "N-PB", size: "Paperback", quantity: 1, unitPricePaise: 29900, mrpPaise: 39900, linePricePaise: 29900, couponSharePaise: 0, returnWindowDays: 0 }],
      events: [{ status: "PLACED", at: "2026-12-19T10:30:00Z" }],
    },
  ],
  totals: { mrpTotalPaise: 439700, itemsValuePaise: 289700, productDiscountPaise: 150000, couponDiscountPaise: 0, deliveryPaise: 4000, totalPaise: 293700 },
  ...over,
});
