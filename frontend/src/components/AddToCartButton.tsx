"use client";

import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import { addToCart, cartErrorKind } from "@/lib/cart";

type Outcome = { kind: "idle" } | { kind: "adding" } | { kind: "added" } | { kind: "failed"; text: string };

/**
 * Add to cart (FR-2.1). A sold-out variant gets a disabled button with the reason next to it (FR-1.6);
 * the server refuses it too. Needs JavaScript, because the cart belongs to the visitor's session (decision D-26).
 */
export default function AddToCartButton({ variantId, inStock }: { variantId: number; inStock: boolean }) {
  const t = useTranslations("Product");
  const tc = useTranslations("Cart");
  const locale = useLocale() as AppLocale;
  const [outcome, setOutcome] = useState<Outcome>({ kind: "idle" });

  async function add() {
    if (outcome.kind === "adding") return; // a second click while waiting must not add twice
    setOutcome({ kind: "adding" });
    try {
      await addToCart(variantId, 1, locale);
      setOutcome({ kind: "added" });
    } catch (error) {
      setOutcome({ kind: "failed", text: reason(error) });
    }
  }

  function reason(error: unknown): string {
    switch (cartErrorKind(error)) {
      case "OUT_OF_STOCK":
        return tc("error_OUT_OF_STOCK");
      case "INSUFFICIENT_STOCK":
        return t("cartLimitReached");
      case "QUANTITY_LIMIT_EXCEEDED":
        return tc("error_QUANTITY_LIMIT_EXCEEDED", { count: 10 });
      case "CART_FULL":
        return tc("error_CART_FULL");
      case "VARIANT_NOT_FOUND":
        return tc("error_VARIANT_NOT_FOUND");
      case "network":
        return tc("error_network");
      default:
        return tc("error_other");
    }
  }

  if (!inStock) {
    return (
      <>
        <button type="button" disabled aria-describedby="cart-note" className="add-to-cart">
          {t("addToCart")}
        </button>
        <p id="cart-note" className="muted">
          {t("cannotAddOutOfStock")}
        </p>
      </>
    );
  }

  return (
    <>
      {/* aria-disabled instead of disabled while adding, so keyboard focus is not lost. */}
      <button
        type="button"
        className="add-to-cart"
        aria-disabled={outcome.kind === "adding" ? "true" : undefined}
        onClick={add}
      >
        {t("addToCart")}
      </button>
      {/* The live region exists from the start, so the screen reader announces text put into it later. */}
      <div role="status" aria-live="polite" className="cart-status">
        {outcome.kind === "adding" ? t("adding") : null}
        {outcome.kind === "added" ? (
          <>
            {t("added")} <Link href="/cart">{t("viewCart")}</Link>
          </>
        ) : null}
      </div>
      {outcome.kind === "failed" ? (
        <p role="alert" className="cart-problem">
          {t("addFailed", { reason: outcome.text })}
        </p>
      ) : null}
    </>
  );
}
