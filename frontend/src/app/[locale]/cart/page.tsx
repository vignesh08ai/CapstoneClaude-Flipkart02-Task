import { setRequestLocale } from "next-intl/server";
import CartView from "@/components/CartView";
import { requireLocale } from "@/i18n/locale";

type Props = { params: Promise<{ locale: string }> };

/**
 * The guest cart (T17, FR-2.1, FR-2.3, FR-2.4). The cart belongs to the visitor's session, so it is read in the
 * browser (CartView), not on the server, where one process serves many visitors (decision D-26).
 */
export default async function CartPage({ params }: Props) {
  setRequestLocale(requireLocale((await params).locale));
  return <CartView />;
}
