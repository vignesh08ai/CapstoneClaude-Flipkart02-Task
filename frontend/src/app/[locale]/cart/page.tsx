import type { Metadata } from "next";
import { getTranslations, setRequestLocale } from "next-intl/server";
import CartView from "@/components/CartView";
import { requireLocale } from "@/i18n/locale";

type Props = { params: Promise<{ locale: string }> };

/** The tab title, in the visitor's language. Needs no data, so the page stays built ahead of time. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const locale = requireLocale((await params).locale);
  const t = await getTranslations({ locale, namespace: "Cart" });
  return { title: t("title") };
}

/**
 * The guest cart (T17, FR-2.1, FR-2.3, FR-2.4). The cart belongs to the visitor's session, so it is read in the
 * browser (CartView), not on the server, where one process serves many visitors (decision D-26).
 */
export default async function CartPage({ params }: Props) {
  setRequestLocale(requireLocale((await params).locale));
  return <CartView />;
}
