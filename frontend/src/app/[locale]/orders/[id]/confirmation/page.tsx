import type { Metadata } from "next";
import { getTranslations, setRequestLocale } from "next-intl/server";
import OrderConfirmationView from "@/components/OrderConfirmationView";
import { requireLocale } from "@/i18n/locale";

type Props = { params: Promise<{ locale: string; id: string }> };

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const locale = requireLocale((await params).locale);
  const t = await getTranslations({ locale, namespace: "Confirmation" });
  return { title: t("title") };
}

/**
 * The order confirmation (T25, FR-3.7). Which order it is comes from the address; what is in it is read in the
 * browser with the visitor's session, because only the session that placed an order may see it (decision D-45). The
 * order number is never looked up on the server, so nothing about an order is in the HTML that everyone is served.
 */
export default async function OrderConfirmationPage({ params }: Props) {
  const { locale, id } = await params;
  setRequestLocale(requireLocale(locale));
  return <OrderConfirmationView orderId={decodeURIComponent(id)} />;
}
