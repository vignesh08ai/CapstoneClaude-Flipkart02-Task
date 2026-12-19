"use client";

import { useLocale, useTranslations } from "next-intl";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useRouter } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import { getCart, type Cart } from "@/lib/cart";
import { formatPaise } from "@/lib/money";
import {
  PAYMENT_METHODS,
  TEST_OUTCOMES,
  checkField,
  classifyFailure,
  newIdempotencyKey,
  normalisePhone,
  placeOrder,
  type CheckoutFailure,
  type FieldName,
  type FieldProblem,
  type OrderRequestBody,
  type PaymentMethod,
  type TestOutcome,
} from "@/lib/orders";

type State = { kind: "loading" } | { kind: "error" } | { kind: "ready"; cart: Cart };

type Values = Record<FieldName, string>;

const EMPTY: Values = { name: "", phone: "", email: "", line1: "", line2: "", landmark: "", city: "", state: "", pin: "" };

/** The fields in the order they appear, so the first wrong one can be focused. */
const ORDER: FieldName[] = ["name", "phone", "email", "line1", "line2", "landmark", "city", "state", "pin"];

const AUTOCOMPLETE: Record<FieldName, string> = {
  name: "name",
  phone: "tel-national",
  email: "email",
  line1: "address-line1",
  line2: "address-line2",
  landmark: "off",
  city: "address-level2",
  state: "address-level1",
  pin: "postal-code",
};

/**
 * Checkout (T25; FR-3.1, FR-3.2, FR-3.7). A guest enters name, phone, email and a delivery address (no saved
 * address book), picks a payment method (all simulated) and places the order. The page shows the server's priced cart
 * and sends the total it showed, so the server can refuse an order whose price changed (decision D-40).
 *
 * Double clicks cannot place two orders: the button ignores clicks while one is in flight, and one Idempotency-Key
 * belongs to one attempt. The same attempt (same cart total, details and payment choice) always reuses its key, so
 * a retry after a lost answer is safe; a changed attempt gets a new key (decision D-45).
 */
export default function CheckoutView() {
  const t = useTranslations("Checkout");
  const locale = useLocale() as AppLocale;
  const router = useRouter();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [values, setValues] = useState<Values>(EMPTY);
  const [problems, setProblems] = useState<Partial<Record<FieldName, FieldProblem | "server">>>({});
  const [method, setMethod] = useState<PaymentMethod>("COD");
  const [outcome, setOutcome] = useState<TestOutcome>("tok_success");
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<CheckoutFailure>();
  const [announcement, setAnnouncement] = useState("");
  const heading = useRef<HTMLHeadingElement>(null);
  const failureBox = useRef<HTMLDivElement>(null);
  const inFlight = useRef(false);
  const lastAttempt = useRef<{ fingerprint: string; key: string } | undefined>(undefined);
  const inputs = useRef<Partial<Record<FieldName, HTMLInputElement | null>>>({});

  useEffect(() => {
    const controller = new AbortController();
    getCart(locale, { signal: controller.signal })
      .then((cart) => {
        setState({ kind: "ready", cart });
        setAnnouncement(t("announceLoaded", { count: cart.itemCount, amount: formatPaise(cart.totals.grandTotalPaise, locale) }));
      })
      .catch(() => {
        if (!controller.signal.aborted) setState({ kind: "error" });
      });
    return () => controller.abort();
  }, [locale, attempt, t]);

  // A refusal is read out and the keyboard moves to it, so nobody has to hunt for what went wrong.
  useEffect(() => {
    if (failure) failureBox.current?.focus();
  }, [failure]);

  const label = (field: FieldName) => t(`label_${field}`);
  const register = (field: FieldName, element: HTMLInputElement | null) => {
    inputs.current[field] = element;
  };

  function problemText(field: FieldName, problem: FieldProblem | "server"): string {
    if (problem === "phone" || problem === "email" || problem === "pin") return t(`fieldError_${problem}`);
    if (problem === "server") return t("fieldError_badCharacters", { field: label(field) });
    return t(`fieldError_${problem}`, { field: label(field) });
  }

  function setValue(field: FieldName, value: string) {
    setValues((v) => ({ ...v, [field]: value }));
    // A mistake is cleared as soon as the field is fixed.
    if (problems[field] && checkField(field, value) === undefined) {
      setProblems((p) => {
        const next = { ...p };
        delete next[field];
        return next;
      });
    }
  }

  function validateAll(): FieldName[] {
    const found: Partial<Record<FieldName, FieldProblem>> = {};
    for (const field of ORDER) {
      const problem = checkField(field, values[field]);
      if (problem) found[field] = problem;
    }
    setProblems(found);
    return ORDER.filter((f) => found[f]);
  }

  function body(cart: Cart): OrderRequestBody {
    return {
      expectedTotalPaise: cart.totals.grandTotalPaise,
      contact: { name: values.name.trim(), phone: normalisePhone(values.phone), email: values.email.trim() },
      address: {
        line1: values.line1.trim(),
        ...(values.line2.trim() ? { line2: values.line2.trim() } : {}),
        ...(values.landmark.trim() ? { landmark: values.landmark.trim() } : {}),
        city: values.city.trim(),
        state: values.state.trim(),
        pin: values.pin.trim(),
      },
      payment: { method, ...(method === "COD" ? {} : { token: outcome }) },
    };
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current || state.kind !== "ready") return; // a second click while one order is being placed does nothing
    setFailure(undefined);
    const wrong = validateAll();
    if (wrong.length > 0) {
      setAnnouncement(t("errorSummary", { count: wrong.length }));
      inputs.current[wrong[0]]?.focus();
      return;
    }
    const cart = state.cart;
    const request = body(cart);
    const fingerprint = JSON.stringify(request);
    if (lastAttempt.current?.fingerprint !== fingerprint) {
      lastAttempt.current = { fingerprint, key: newIdempotencyKey() };
    }
    inFlight.current = true;
    setSubmitting(true);
    setAnnouncement(t("announcePlacing"));
    try {
      const order = await placeOrder(request, lastAttempt.current.key, locale);
      router.push(`/orders/${order.orderId}/confirmation`);
    } catch (error) {
      const result = classifyFailure(error);
      setFailure(result);
      setAnnouncement(t("failureHeading"));
      if (result.kind === "validation") {
        const marked: Partial<Record<FieldName, "server">> = {};
        for (const field of Object.keys(result.fields) as FieldName[]) marked[field] = "server";
        setProblems(marked);
      }
      // After a price or stock refusal the server's cart is the truth: show it, so the next attempt uses the new total.
      if (result.kind === "priceChanged" || result.kind === "stock" || result.kind === "coupon") {
        try {
          const fresh = await getCart(locale);
          setState({ kind: "ready", cart: fresh });
        } catch {
          // keep showing the last cart; the message already says what happened
        }
      }
    } finally {
      inFlight.current = false;
      setSubmitting(false);
    }
  }

  return (
    <section aria-labelledby="checkout-heading" className="checkout">
      <h1 id="checkout-heading" tabIndex={-1} ref={heading}>
        {t("title")}
      </h1>
      <div role="status" aria-live="polite" className="visually-hidden">
        {announcement}
      </div>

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

      {state.kind === "ready" && state.cart.items.length === 0 && failure?.kind !== "cartEmpty" ? (
        <div className="notice">
          <h2>{t("emptyTitle")}</h2>
          <p>{t("emptyBody")}</p>
          <Link href="/search">{t("continueShopping")}</Link>
        </div>
      ) : null}

      {failure ? (
        <div ref={failureBox} tabIndex={-1} role="alert" className="cart-problem checkout-failure">
          <h2>{t("failureHeading")}</h2>
          <FailureText failure={failure} cart={state.kind === "ready" ? state.cart : undefined} locale={locale} />
        </div>
      ) : null}

      {state.kind === "ready" && state.cart.items.length > 0 ? (
        <div className="checkout-layout">
          <form onSubmit={submit} noValidate aria-busy={submitting} className="checkout-form">
            <p className="muted">{t("requiredNote")}</p>

            <fieldset>
              <legend>{t("contactHeading")}</legend>
              {(["name", "phone", "email"] as const).map((field) => (
                <Field key={field} field={field} values={values} problems={problems} register={register} setValue={setValue} label={label(field)} text={problemText} hint={field === "phone" ? t("hint_phone") : undefined} inputMode={field === "phone" ? "tel" : field === "email" ? "email" : undefined} type={field === "email" ? "email" : "text"} />
              ))}
            </fieldset>

            <fieldset>
              <legend>{t("addressHeading")}</legend>
              {(["line1", "line2", "landmark", "city", "state", "pin"] as const).map((field) => (
                <Field key={field} field={field} values={values} problems={problems} register={register} setValue={setValue} label={label(field)} text={problemText} hint={field === "pin" ? t("hint_pin") : undefined} inputMode={field === "pin" ? "numeric" : undefined} maxLength={field === "pin" ? 6 : undefined} />
              ))}
            </fieldset>

            <fieldset className="payment-choice">
              <legend>{t("paymentHeading")}</legend>
              {PAYMENT_METHODS.map((m) => (
                <div key={m} className="choice">
                  <input
                    type="radio"
                    id={`pay-${m}`}
                    name="payment"
                    value={m}
                    checked={method === m}
                    onChange={() => setMethod(m)}
                    aria-describedby={`pay-${m}-hint`}
                  />
                  <label htmlFor={`pay-${m}`}>{t(`pay_${m}`)}</label>
                  <p id={`pay-${m}-hint`} className="muted">
                    {t(`payHint_${m}`)}
                  </p>
                </div>
              ))}
              {method !== "COD" ? (
                <div className="demo-payment">
                  <p id="demo-notice" className="muted">
                    {t("demoNotice")}
                  </p>
                  <label htmlFor="demo-outcome">{t("demoLabel")}</label>
                  <select id="demo-outcome" value={outcome} onChange={(e) => setOutcome(e.target.value as TestOutcome)} aria-describedby="demo-notice">
                    {TEST_OUTCOMES.map((o) => (
                      <option key={o} value={o}>
                        {t(`outcome_${o}`)}
                      </option>
                    ))}
                  </select>
                </div>
              ) : null}
            </fieldset>

            {/* aria-disabled, not disabled: a button that disables itself while focused would drop keyboard focus. */}
            <button type="submit" className="place-order" aria-disabled={submitting ? "true" : undefined}>
              {submitting ? t("placing") : t("placeOrder")}
            </button>
            <p>
              <Link href="/cart">{t("backToCart")}</Link>
            </p>
          </form>

          <OrderSummary cart={state.cart} locale={locale} />
        </div>
      ) : null}
    </section>
  );
}

function Field({
  field,
  values,
  problems,
  register,
  setValue,
  label,
  text,
  hint,
  inputMode,
  type = "text",
  maxLength,
}: {
  field: FieldName;
  values: Values;
  problems: Partial<Record<FieldName, FieldProblem | "server">>;
  register: (field: FieldName, element: HTMLInputElement | null) => void;
  setValue: (field: FieldName, value: string) => void;
  label: string;
  text: (field: FieldName, problem: FieldProblem | "server") => string;
  hint?: string;
  inputMode?: "tel" | "email" | "numeric";
  type?: "text" | "email";
  maxLength?: number;
}) {
  const problem = problems[field];
  const describedBy = [hint ? `${field}-hint` : undefined, problem ? `${field}-error` : undefined].filter(Boolean).join(" ");
  return (
    <div className="field">
      <label htmlFor={`field-${field}`}>{label}</label>
      <input
        id={`field-${field}`}
        name={field}
        type={type}
        inputMode={inputMode}
        autoComplete={AUTOCOMPLETE[field]}
        maxLength={maxLength}
        value={values[field]}
        ref={(el) => register(field, el)}
        onChange={(e) => setValue(field, e.target.value)}
        aria-invalid={problem ? true : undefined}
        aria-describedby={describedBy || undefined}
      />
      {hint ? (
        <p id={`${field}-hint`} className="muted">
          {hint}
        </p>
      ) : null}
      {problem ? (
        <p id={`${field}-error`} className="field-error">
          {text(field, problem)}
        </p>
      ) : null}
    </div>
  );
}

/** What went wrong, in the visitor's language and with the way forward. */
function FailureText({ failure, cart, locale }: { failure: CheckoutFailure; cart?: Cart; locale: AppLocale }) {
  const t = useTranslations("Checkout");
  switch (failure.kind) {
    case "priceChanged":
      return (
        <p>
          {failure.currentTotalPaise === undefined
            ? t("failure_priceChangedNoAmount")
            : t("failure_priceChanged", { amount: formatPaise(failure.currentTotalPaise, locale) })}
        </p>
      );
    case "stock":
      return (
        <>
          <p>{t("failure_stock")}</p>
          <ul>
            {failure.lines.map((line) => (
              <li key={line.variantId}>
                {t(`stockLine_${line.action}`, { title: line.title, requested: line.requested, available: line.available })}
              </li>
            ))}
          </ul>
        </>
      );
    case "coupon": {
      const known = ["COUPON_EXPIRED", "COUPON_NOT_YET_VALID", "COUPON_USAGE_LIMIT_REACHED", "COUPON_MIN_ORDER_NOT_MET"];
      const reason = known.includes(failure.code) ? t(`couponReason_${failure.code}` as "couponReason_COUPON_EXPIRED") : t("couponReason_other");
      return (
        <p>
          {t("failure_coupon", { code: cart?.coupon?.code ?? "", reason })} <Link href="/cart">{t("goToCart")}</Link>
        </p>
      );
    }
    case "payment":
      return <p>{t(`failure_${failure.code}`)}</p>;
    case "validation":
      return <p>{t("errorSummary", { count: Math.max(1, Object.keys(failure.fields).length) })}</p>;
    case "cartEmpty":
      return (
        <p>
          {t("failure_cartEmpty")} <Link href="/search">{t("continueShopping")}</Link>
        </p>
      );
    case "rateLimited":
      return <p>{t("failure_rateLimited")}</p>;
    case "session":
      return (
        <p>
          {t("failure_session")} <Link href="/search">{t("continueShopping")}</Link>
        </p>
      );
    case "network":
      return <p>{t("failure_network")}</p>;
    case "other":
      return <p>{t("failure_other")}</p>;
  }
}

/** The server's priced cart, per seller shipment, and the total. Every amount is formatted, never added up here (decision D-35). */
function OrderSummary({ cart, locale }: { cart: Cart; locale: AppLocale }) {
  const t = useTranslations("Checkout");
  const { totals, coupon } = cart;
  const money = (paise: number) => formatPaise(paise, locale);
  return (
    <aside aria-labelledby="summary-heading" className="cart-summary checkout-summary">
      <h2 id="summary-heading">{t("summaryHeading")}</h2>
      {cart.shipments.map((shipment) => (
        <section key={shipment.sellerId} aria-labelledby={`sum-ship-${shipment.sellerId}`}>
          <h3 id={`sum-ship-${shipment.sellerId}`}>{t("shipmentFrom", { seller: shipment.sellerName })}</h3>
          <ul className="summary-lines">
            {shipment.variantIds
              .map((id) => cart.items.find((l) => l.variantId === id))
              .filter((l) => l !== undefined)
              .map((line) => (
                <li key={line.variantId}>
                  <span>{t("lineSummary", { title: line.title, quantity: line.quantity })}</span> <span>{money(line.linePricePaise)}</span>
                </li>
              ))}
          </ul>
          <p className="shipment-delivery">
            {t("deliveryFrom", { seller: shipment.sellerName })}: <strong>{shipment.freeDelivery ? t("free") : money(shipment.deliveryChargePaise)}</strong>
          </p>
        </section>
      ))}
      {coupon && !coupon.applied ? <p className="cart-problem">{t("couponNotApplied", { code: coupon.code })}</p> : null}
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
    </aside>
  );
}
