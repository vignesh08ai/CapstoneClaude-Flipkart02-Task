"use client";

import { useLocale, useTranslations } from "next-intl";
import Image from "next/image";
import { useEffect, useRef, useState } from "react";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import {
  cartErrorKind,
  getCart,
  removeCartItem,
  setCartQuantity,
  type Cart,
  type CartLine,
} from "@/lib/cart";
import { isShowableImage } from "@/lib/catalogue";
import { formatPaise } from "@/lib/money";

type State = { kind: "loading" } | { kind: "error" } | { kind: "ready"; cart: Cart };

const variantLabel = (line: CartLine) => [line.size, line.colour].filter(Boolean).join(", ");

/**
 * The cart page (T17). Lines with quantity change, remove, stock-limit messages, empty, loading and error states.
 * It shows each line's catalogue price and quantity x price and nothing else: no total, delivery charge,
 * discount or coupon, which are on hold (T15, T15a). Changes are announced in a polite live region and
 * keyboard focus is kept on the control used (or moved to the heading when a line disappears).
 */
export default function CartView() {
  const t = useTranslations("Cart");
  const locale = useLocale() as AppLocale;
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [busy, setBusy] = useState(false);
  const [announcement, setAnnouncement] = useState("");
  const [problem, setProblem] = useState<string>();
  const heading = useRef<HTMLHeadingElement>(null);

  useEffect(() => {
    const controller = new AbortController();
    getCart(locale, { signal: controller.signal })
      .then((cart) => {
        setState({ kind: "ready", cart });
        setAnnouncement(t("announceLoaded", { count: cart.itemCount }));
      })
      .catch(() => {
        if (!controller.signal.aborted) setState({ kind: "error" });
      });
    return () => controller.abort();
  }, [locale, attempt, t]);

  function errorText(error: unknown, limit: number): string {
    switch (cartErrorKind(error)) {
      case "OUT_OF_STOCK":
        return t("error_OUT_OF_STOCK");
      case "INSUFFICIENT_STOCK":
        return t("error_INSUFFICIENT_STOCK");
      case "QUANTITY_LIMIT_EXCEEDED":
        return t("error_QUANTITY_LIMIT_EXCEEDED", { count: limit });
      case "CART_FULL":
        return t("error_CART_FULL");
      case "VARIANT_NOT_FOUND":
        return t("error_VARIANT_NOT_FOUND");
      case "CART_ITEM_NOT_FOUND":
        return t("error_CART_ITEM_NOT_FOUND");
      case "network":
        return t("error_network");
      default:
        return t("error_other");
    }
  }

  /** Runs one change. A refusal leaves the cart as it was; the cart is read again so the page shows the truth. */
  async function change(action: () => Promise<Cart>, done: (cart: Cart) => string, movesFocus = false) {
    if (busy || state.kind !== "ready") return; // one change at a time, so clicks cannot overtake each other
    const limit = state.cart.maxQuantityPerLine;
    setBusy(true);
    setProblem(undefined);
    try {
      const cart = await action();
      setState({ kind: "ready", cart });
      setAnnouncement(done(cart));
      if (movesFocus) heading.current?.focus();
    } catch (error) {
      setProblem(errorText(error, limit));
      try {
        setState({ kind: "ready", cart: await getCart(locale) });
      } catch {
        // keep showing the last cart; the message above already says what went wrong
      }
    } finally {
      setBusy(false);
    }
  }

  const setQuantity = (line: CartLine, quantity: number) =>
    change(
      () => setCartQuantity(line.variantId, quantity, locale),
      () => t("announceQuantity", { title: line.title, count: quantity }),
    );

  const remove = (line: CartLine) =>
    change(
      () => removeCartItem(line.variantId, locale),
      () => t("announceRemoved", { title: line.title }),
      true,
    );

  return (
    <section aria-labelledby="cart-heading" className="cart">
      <h1 id="cart-heading" tabIndex={-1} ref={heading}>
        {t("title")}
      </h1>
      {/* Always present, so text put into it later is announced. */}
      <div role="status" aria-live="polite" className="visually-hidden">
        {announcement}
      </div>
      {problem ? (
        <p role="alert" className="cart-problem">
          {problem}
        </p>
      ) : null}

      {state.kind === "loading" ? <p>{t("loading")}</p> : null}

      {state.kind === "error" ? (
        <div role="alert" className="notice">
          <h2>{t("errorTitle")}</h2>
          <p>{t("errorBody")}</p>
          <button
            type="button"
            onClick={() => {
              setState({ kind: "loading" });
              setAttempt((n) => n + 1);
            }}
          >
            {t("tryAgain")}
          </button>
        </div>
      ) : null}

      {state.kind === "ready" && state.cart.items.length === 0 ? (
        <div className="notice">
          <h2>{t("emptyTitle")}</h2>
          <p>{t("emptyBody")}</p>
          <Link href="/search">{t("continueShopping")}</Link>
        </div>
      ) : null}

      {state.kind === "ready" && state.cart.items.length > 0 ? (
        <>
          <p>{t("itemCount", { count: state.cart.itemCount })}</p>
          <p className="muted">{t("pricingNote")}</p>
          <ul className="cart-lines" aria-label={t("lines")} aria-busy={busy}>
            {state.cart.items.map((line) => (
              <CartLineItem
                key={line.variantId}
                line={line}
                limit={state.cart.maxQuantityPerLine}
                locale={locale}
                onQuantity={setQuantity}
                onRemove={remove}
              />
            ))}
          </ul>
        </>
      ) : null}
    </section>
  );
}

function CartLineItem({
  line,
  limit,
  locale,
  onQuantity,
  onRemove,
}: {
  line: CartLine;
  limit: number;
  locale: AppLocale;
  onQuantity: (line: CartLine, quantity: number) => void;
  onRemove: (line: CartLine) => void;
}) {
  const t = useTranslations("Cart");
  const label = variantLabel(line);
  const atMax = line.quantity >= line.maxQuantity;
  const note =
    line.stockIssue === "OUT_OF_STOCK"
      ? t("outOfStockLine")
      : line.stockIssue === "REDUCED"
        ? t("reducedLine", { count: line.maxQuantity, quantity: line.quantity })
        : atMax
          ? line.maxQuantity < limit
            ? t("maxReachedStock", { count: line.maxQuantity })
            : t("maxReachedLimit", { count: limit })
          : undefined;
  const noteId = `cart-note-${line.variantId}`;
  const canDecrease = line.quantity > 1;
  const canIncrease = !atMax && line.stockIssue === undefined;

  return (
    <li className="cart-line">
      <div className="cart-line-image">
        {isShowableImage(line.imageUrl ?? null) ? (
          // The title next to the picture already names the item.
          <Image src={line.imageUrl as string} alt="" width={96} height={96} sizes="6rem" />
        ) : null}
      </div>
      <div className="cart-line-body">
        <h2 className="cart-line-title">
          <Link href={{ pathname: `/products/${line.productId}`, query: { variant: String(line.variantId) } }}>
            {line.title}
          </Link>
        </h2>
        {label ? <p className="muted">{label}</p> : null}
        <p>{t("unitPrice", { amount: formatPaise(line.unitPricePaise, locale) })}</p>
        <div role="group" aria-label={t("quantityLabel", { title: line.title })} className="quantity">
          {/* aria-disabled, not disabled: a control that disables itself while focused would drop keyboard focus. */}
          <button
            type="button"
            aria-label={t("decrease", { title: line.title })}
            aria-disabled={canDecrease ? undefined : "true"}
            onClick={() => canDecrease && onQuantity(line, line.quantity - 1)}
          >
            <span aria-hidden="true">−</span>
          </button>
          <span className="quantity-value">{line.quantity}</span>
          <button
            type="button"
            aria-label={t("increase", { title: line.title })}
            aria-describedby={note ? noteId : undefined}
            aria-disabled={canIncrease ? undefined : "true"}
            onClick={() => canIncrease && onQuantity(line, line.quantity + 1)}
          >
            <span aria-hidden="true">+</span>
          </button>
        </div>
        {note ? (
          <p id={noteId} className="cart-line-note">
            {note}
          </p>
        ) : null}
        <p>{t("lineSum", { quantity: line.quantity, unit: formatPaise(line.unitPricePaise, locale), amount: formatPaise(line.linePricePaise, locale) })}</p>
        <button type="button" className="cart-remove" aria-label={t("removeLabel", { title: line.title })} onClick={() => onRemove(line)}>
          {t("remove")}
        </button>
      </div>
    </li>
  );
}
