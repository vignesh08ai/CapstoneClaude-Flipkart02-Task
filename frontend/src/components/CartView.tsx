"use client";

import { useLocale, useTranslations } from "next-intl";
import Image from "next/image";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import {
  applyCoupon,
  cartErrorKind,
  getCart,
  removeCartItem,
  removeCoupon,
  setCartQuantity,
  type Cart,
  type CartCoupon,
  type CartLine,
  type Shipment,
} from "@/lib/cart";
import { isShowableImage } from "@/lib/catalogue";
import { formatPaise } from "@/lib/money";

type State = { kind: "loading" } | { kind: "error" } | { kind: "ready"; cart: Cart };

const variantLabel = (line: CartLine) => [line.size, line.colour].filter(Boolean).join(", ");

/**
 * The cart page (T17, T19). Lines grouped by seller shipment, each with its % off and struck-through M.R.P.;
 * quantity change, remove, stock-limit messages; a coupon box (apply, remove, plain reasons); the delivery charge
 * of every shipment; and the price details (FR-2.2, FR-2.5 to FR-2.10). Every amount comes from the server in paise
 * and is shown with formatPaise: the page never adds up money itself. Changes are announced in a polite live region
 * and keyboard focus is kept on the control used (or moved to a heading when what was used disappears).
 */
export default function CartView() {
  const t = useTranslations("Cart");
  const locale = useLocale() as AppLocale;
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [busy, setBusy] = useState(false);
  const [announcement, setAnnouncement] = useState("");
  const [problem, setProblem] = useState<string>();
  const [couponCode, setCouponCode] = useState("");
  const [couponError, setCouponError] = useState<string>();
  const [focusCouponInput, setFocusCouponInput] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const couponHeading = useRef<HTMLHeadingElement>(null);
  const couponInput = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const controller = new AbortController();
    getCart(locale, { signal: controller.signal })
      .then((cart) => {
        setState({ kind: "ready", cart });
        setAnnouncement(withCouponNote(t("announceLoaded", { count: cart.itemCount }), cart));
      })
      .catch(() => {
        if (!controller.signal.aborted) setState({ kind: "error" });
      });
    return () => controller.abort();
  }, [locale, attempt, t]); // eslint-disable-line react-hooks/exhaustive-deps -- withCouponNote only reads t and locale

  // After the coupon is removed the entry box appears again: put the cursor in it.
  useEffect(() => {
    if (focusCouponInput && couponInput.current) {
      couponInput.current.focus();
      setFocusCouponInput(false);
    }
  }, [focusCouponInput]);

  /** Why the coupon on the cart is not being used (it can stop qualifying when the cart changes), in the visitor's language. */
  function couponProblemText(coupon: CartCoupon): string {
    switch (coupon.problem?.code) {
      case "COUPON_MIN_ORDER_NOT_MET":
        return t("couponProblem_COUPON_MIN_ORDER_NOT_MET", { amount: formatPaise(coupon.minOrderPaise, locale) });
      case "COUPON_EXPIRED":
        return t("couponProblem_COUPON_EXPIRED");
      case "COUPON_NOT_YET_VALID":
        return t("couponProblem_COUPON_NOT_YET_VALID");
      case "COUPON_USAGE_LIMIT_REACHED":
        return t("couponProblem_COUPON_USAGE_LIMIT_REACHED");
      default:
        return t("couponProblem_other");
    }
  }

  /** The announcement for a change, plus a plain notice when the coupon no longer applies (so it is never silent). */
  function withCouponNote(text: string, cart: Cart): string {
    const coupon = cart.coupon;
    return coupon && !coupon.applied ? `${text} ${t("couponNotUsed", { code: coupon.code, reason: couponProblemText(coupon) })}` : text;
  }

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
      case "RATE_LIMITED":
        return t("error_RATE_LIMITED");
      case "network":
        return t("error_network");
      default:
        return t("error_other");
    }
  }

  /** Runs one change. A refusal leaves the cart as it was; the cart is read again so the page shows the truth. */
  async function change(action: () => Promise<Cart>, done: (cart: Cart) => string, movesFocus = false, onDone?: () => void) {
    if (busy || state.kind !== "ready") return; // one change at a time, so clicks cannot overtake each other
    const limit = state.cart.maxQuantityPerLine;
    setBusy(true);
    setProblem(undefined);
    setCouponError(undefined);
    try {
      const cart = await action();
      setState({ kind: "ready", cart });
      setAnnouncement(withCouponNote(done(cart), cart));
      if (movesFocus) heading.current?.focus();
      onDone?.();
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

  const dropCoupon = () =>
    change(
      () => removeCoupon(locale),
      () => t("announceCouponRemoved"),
      false,
      () => setFocusCouponInput(true),
    );

  /** Why a coupon was refused, in the visitor's language. */
  function couponErrorText(error: unknown): string {
    switch (cartErrorKind(error)) {
      case "COUPON_NOT_FOUND":
        return t("couponError_COUPON_NOT_FOUND");
      case "COUPON_NOT_YET_VALID":
        return t("couponError_COUPON_NOT_YET_VALID");
      case "COUPON_EXPIRED":
        return t("couponError_COUPON_EXPIRED");
      case "COUPON_MIN_ORDER_NOT_MET":
        return t("couponError_COUPON_MIN_ORDER_NOT_MET");
      case "COUPON_USAGE_LIMIT_REACHED":
        return t("couponError_COUPON_USAGE_LIMIT_REACHED");
      case "CART_EMPTY":
        return t("couponError_CART_EMPTY");
      case "RATE_LIMITED":
        return t("couponError_RATE_LIMITED");
      case "network":
        return t("error_network");
      default:
        return t("error_other");
    }
  }

  async function submitCoupon(event: FormEvent) {
    event.preventDefault();
    if (busy || state.kind !== "ready") return;
    const code = couponCode.trim();
    if (!code) {
      setCouponError(t("couponError_empty"));
      couponInput.current?.focus();
      return;
    }
    setBusy(true);
    setProblem(undefined);
    setCouponError(undefined);
    try {
      const cart = await applyCoupon(code, locale);
      setState({ kind: "ready", cart });
      setCouponCode("");
      const saved = cart.coupon?.applied ? cart.coupon.discountPaise : 0;
      setAnnouncement(t("announceCouponApplied", { code: cart.coupon?.code ?? code, amount: formatPaise(saved, locale) }));
      couponHeading.current?.focus();
    } catch (error) {
      setCouponError(couponErrorText(error));
      couponInput.current?.focus();
    } finally {
      setBusy(false);
    }
  }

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
          <div aria-busy={busy}>
            {state.cart.shipments.map((shipment) => (
              <ShipmentGroup
                key={shipment.sellerId}
                shipment={shipment}
                lines={shipment.variantIds
                  .map((id) => state.cart.items.find((l) => l.variantId === id))
                  .filter((l): l is CartLine => l !== undefined)}
                limit={state.cart.maxQuantityPerLine}
                locale={locale}
                onQuantity={setQuantity}
                onRemove={remove}
              />
            ))}
          </div>

          <section aria-labelledby="coupon-heading" className="cart-coupon">
            <h2 id="coupon-heading" tabIndex={-1} ref={couponHeading}>
              {t("couponTitle")}
            </h2>
            {state.cart.coupon?.applied ? (
              <p>
                {t("couponApplied", { code: state.cart.coupon.code, amount: formatPaise(state.cart.coupon.discountPaise, locale) })}{" "}
                <button
                  type="button"
                  className="cart-remove"
                  aria-label={t("couponRemoveLabel", { code: state.cart.coupon.code })}
                  onClick={dropCoupon}
                >
                  {t("remove")}
                </button>
              </p>
            ) : (
              <>
                {state.cart.coupon ? (
                  <p className="cart-problem">
                    {t("couponNotUsed", { code: state.cart.coupon.code, reason: couponProblemText(state.cart.coupon) })}{" "}
                    <button
                      type="button"
                      className="cart-remove"
                      aria-label={t("couponRemoveLabel", { code: state.cart.coupon.code })}
                      onClick={dropCoupon}
                    >
                      {t("remove")}
                    </button>
                  </p>
                ) : null}
                <form onSubmit={submitCoupon} className="coupon-form" noValidate>
                  <label htmlFor="coupon-code">{t("couponLabel")}</label>
                  <input
                    id="coupon-code"
                    ref={couponInput}
                    name="code"
                    type="text"
                    autoComplete="off"
                    autoCapitalize="characters"
                    spellCheck={false}
                    maxLength={40}
                    value={couponCode}
                    onChange={(e) => setCouponCode(e.target.value)}
                    aria-invalid={couponError ? true : undefined}
                    aria-describedby={couponError ? "coupon-error" : "coupon-hint"}
                  />
                  <button type="submit" aria-disabled={busy ? "true" : undefined}>
                    {t("couponApply")}
                  </button>
                  <p id="coupon-hint" className="muted">
                    {t("couponHint")}
                  </p>
                  {couponError ? (
                    <p id="coupon-error" role="alert" className="cart-problem">
                      {couponError}
                    </p>
                  ) : null}
                </form>
              </>
            )}
          </section>

          <PriceDetails cart={state.cart} locale={locale} />

          {/* A plain link: it works without JavaScript and the checkout page reads the cart again itself (T25). */}
          <p>
            <Link href="/checkout" className="place-order">
              {t("checkout")}
            </Link>
          </p>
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
        <h3 className="cart-line-title">
          <Link href={{ pathname: `/products/${line.productId}`, query: { variant: String(line.variantId) } }}>
            {line.title}
          </Link>
        </h3>
        {label ? <p className="muted">{label}</p> : null}
        <p className="cart-line-price">
          <span>{t("unitPrice", { amount: formatPaise(line.unitPricePaise, locale) })}</span>
          {line.percentOff > 0 && line.mrpPaise > line.unitPricePaise ? (
            <>
              {" "}
              <s className="muted">
                <span className="visually-hidden">{t("mrp", { amount: "" })}</span>
                {formatPaise(line.mrpPaise, locale)}
              </s>{" "}
              <span className="discount">{t("percentOff", { percent: line.percentOff })}</span>
            </>
          ) : null}
        </p>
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

/** One seller's shipment: its lines and its own delivery charge, or "free delivery" (FR-2.9). */
function ShipmentGroup({
  shipment,
  lines,
  limit,
  locale,
  onQuantity,
  onRemove,
}: {
  shipment: Shipment;
  lines: CartLine[];
  limit: number;
  locale: AppLocale;
  onQuantity: (line: CartLine, quantity: number) => void;
  onRemove: (line: CartLine) => void;
}) {
  const t = useTranslations("Cart");
  const id = `shipment-${shipment.sellerId}`;
  return (
    <section aria-labelledby={id} className="cart-shipment">
      <h2 id={id}>{t("shipmentFrom", { seller: shipment.sellerName })}</h2>
      <ul className="cart-lines" aria-label={t("linesFrom", { seller: shipment.sellerName })}>
        {lines.map((line) => (
          <CartLineItem key={line.variantId} line={line} limit={limit} locale={locale} onQuantity={onQuantity} onRemove={onRemove} />
        ))}
      </ul>
      <p className="shipment-delivery">
        {shipment.freeDelivery ? (
          <strong>{t("freeDelivery")}</strong>
        ) : (
          <>
            <strong>{t("deliveryCharge", { amount: formatPaise(shipment.deliveryChargePaise, locale) })}</strong>{" "}
            <span className="muted">{t("freeDeliveryHint", { amount: formatPaise(shipment.freeDeliveryRemainingPaise, locale) })}</span>
          </>
        )}
      </p>
    </section>
  );
}

/** The price details: M.R.P. total, discounts, delivery and the total to pay (FR-2.2). */
function PriceDetails({ cart, locale }: { cart: Cart; locale: AppLocale }) {
  const t = useTranslations("Cart");
  const { totals, coupon } = cart;
  const saved = totals.productDiscountPaise + totals.couponDiscountPaise;
  const money = (paise: number) => formatPaise(paise, locale);
  return (
    <section aria-labelledby="summary-heading" className="cart-summary">
      <h2 id="summary-heading">{t("summaryTitle")}</h2>
      <dl>
        <div>
          <dt>{t("summaryItems", { count: cart.itemCount })}</dt>
          <dd>{money(totals.mrpTotalPaise)}</dd>
        </div>
        {totals.productDiscountPaise > 0 ? (
          <div>
            <dt>{t("summaryDiscount")}</dt>
            <dd>−{money(totals.productDiscountPaise)}</dd>
          </div>
        ) : null}
        {coupon?.applied && totals.couponDiscountPaise > 0 ? (
          <div>
            <dt>{t("summaryCoupon", { code: coupon.code })}</dt>
            <dd>−{money(totals.couponDiscountPaise)}</dd>
          </div>
        ) : null}
        <div>
          <dt>{t("summaryDelivery")}</dt>
          <dd>{totals.deliveryPaise === 0 ? t("free") : money(totals.deliveryPaise)}</dd>
        </div>
        <div className="summary-total">
          <dt>{t("summaryTotal")}</dt>
          <dd>{money(totals.grandTotalPaise)}</dd>
        </div>
      </dl>
      {saved > 0 ? <p className="discount">{t("summarySaved", { amount: money(saved) })}</p> : null}
    </section>
  );
}
