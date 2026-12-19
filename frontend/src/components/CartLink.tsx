"use client";

import { useLocale, useTranslations } from "next-intl";
import { useEffect, useSyncExternalStore } from "react";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import { getCartCount, refreshCartCount, subscribeToCartCount } from "@/lib/cart";

/**
 * The Cart link in the header with the number of items in the cart (sum of quantities, decision D-27).
 *
 * The page itself is built once and shared by every visitor, so it cannot contain anyone's count. The count
 * is read in the browser after the page has loaded and kept up to date by the cart store when the visitor
 * adds, changes or removes something. Until it is known, when it is zero, and when the cart cannot be read,
 * the link is just "Cart".
 */
export default function CartLink() {
  const t = useTranslations("Common");
  const locale = useLocale() as AppLocale;
  // The server (and the first browser render) never has a count, so the HTML matches.
  const count = useSyncExternalStore(subscribeToCartCount, getCartCount, () => undefined);

  useEffect(() => {
    const controller = new AbortController();
    void refreshCartCount(locale, { signal: controller.signal });
    return () => controller.abort();
  }, [locale]);

  const shown = count !== undefined && count > 0;
  return (
    <Link href="/cart" className="cart-link" aria-label={shown ? t("cartLinkWithCount", { count }) : undefined}>
      {t("cartLink")}
      {shown ? (
        <span className="cart-count" aria-hidden="true">
          {count}
        </span>
      ) : null}
    </Link>
  );
}
