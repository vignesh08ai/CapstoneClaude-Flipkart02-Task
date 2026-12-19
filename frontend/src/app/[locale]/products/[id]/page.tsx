import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { setRequestLocale } from "next-intl/server";
import ProductDetailView from "@/components/ProductDetailView";
import { requireLocale } from "@/i18n/locale";
import { ApiError, NetworkError } from "@/lib/api";
import { getProduct, parseId, type ProductDetail, type RawParams } from "@/lib/catalogue";

type Props = {
  params: Promise<{ locale: string; id: string }>;
  searchParams: Promise<RawParams>;
};

/**
 * The tab title is the product's name, in the visitor's language (React escapes it). The product page is already
 * rendered on every request, so this adds no uncached rendering; the second identical request in one render is
 * shared by Next.js. Any failure gives no title of its own, and the page then shows the site title.
 */
export async function generateMetadata({ params }: Pick<Props, "params">): Promise<Metadata> {
  const { locale: rawLocale, id: rawId } = await params;
  const id = parseId(rawId);
  if (id === undefined) return {};
  try {
    return { title: (await getProduct(id, requireLocale(rawLocale))).title };
  } catch {
    return {};
  }
}

/**
 * Product detail (FR-1.4 to FR-1.6), fetched on the server so the product is in the HTML itself.
 * The chosen variant is the `variant` parameter of the address, so choosing one is an ordinary link (decision D-23).
 */
export default async function ProductPage({ params, searchParams }: Props) {
  const { locale: rawLocale, id: rawId } = await params;
  const locale = requireLocale(rawLocale);
  setRequestLocale(locale);

  // Not a positive whole number (abc, -1, 0, a huge number): no such product, so the backend is not asked.
  const id = parseId(rawId);
  if (id === undefined) notFound();
  const variantId = parseId((await searchParams).variant);

  let product: ProductDetail | undefined;
  try {
    product = await getProduct(id, locale);
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) notFound();
    // Unreachable or failing backend: show the plain-language message. Anything else is a bug and should surface.
    if (!(error instanceof NetworkError || error instanceof ApiError)) throw error;
  }
  return <ProductDetailView product={product} productId={id} variantId={variantId} />;
}
