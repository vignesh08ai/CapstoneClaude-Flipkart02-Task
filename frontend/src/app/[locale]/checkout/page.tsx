import type { Metadata } from "next";
import { getTranslations, setRequestLocale } from "next-intl/server";
import CheckoutView from "@/components/CheckoutView";
import { requireLocale } from "@/i18n/locale";

type Props = { params: Promise<{ locale: string }> };

/** The tab title, in the visitor's language. Needs no data, so the page stays built ahead of time. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const locale = requireLocale((await params).locale);
  const t = await getTranslations({ locale, namespace: "Checkout" });
  return { title: t("title") };
}

/**
 * Checkout (T25, FR-3.1, FR-3.2). The cart and the order belong to the visitor's session, so the page is a shell and
 * the form runs in the browser (CheckoutView), like the cart (decision D-26).
 */
export default async function CheckoutPage({ params }: Props) {
  setRequestLocale(requireLocale((await params).locale));
  return <CheckoutView />;
}
