"use client";

import { useLocale, useTranslations } from "next-intl";
import Image from "next/image";
import { useEffect, useRef, useState } from "react";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import { isShowableImage } from "@/lib/catalogue";
import { formatPaise } from "@/lib/money";
import { getOrder, type Order, type OrderLine } from "@/lib/orders";

type State = { kind: "loading" } | { kind: "error" } | { kind: "notFound" } | { kind: "ready"; order: Order };

const STATUSES = ["PLACED", "PACKED", "SHIPPED", "OUT_FOR_DELIVERY", "DELIVERED", "DELIVERY_FAILED", "CANCELLED", "IN_PROGRESS"] as const;
type Status = (typeof STATUSES)[number];

/**
 * The order confirmation (T25; FR-3.7): the order number, the delivery address, one block per seller shipment with its
 * status, and the price details, all as the server saved them. It is read in the browser with the visitor's own session
 * cookie: only the session that placed an order can read it, so another browser gets "not found", exactly like for a
 * number that does not exist (NFR-8b, decision D-45).
 */
export default function OrderConfirmationView({ orderId }: { orderId: string }) {
  const t = useTranslations("Confirmation");
  const locale = useLocale() as AppLocale;
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const heading = useRef<HTMLHeadingElement>(null);

  useEffect(() => {
    const controller = new AbortController();
    getOrder(orderId, { signal: controller.signal })
      .then((order) => setState(order ? { kind: "ready", order } : { kind: "notFound" }))
      .catch(() => {
        if (!controller.signal.aborted) setState({ kind: "error" });
      });
    return () => controller.abort();
  }, [orderId, attempt]);

  // The page is a new screen: move the reader to its heading so the result of placing the order is announced.
  useEffect(() => {
    if (state.kind !== "loading") heading.current?.focus();
  }, [state.kind]);

  const money = (paise: number) => formatPaise(paise, locale);
  const statusText = (status: string) => ((STATUSES as readonly string[]).includes(status) ? t(`status_${status as Status}`) : status);
  // Indian date style and Indian time, whatever the server's or the browser's own time zone (NFR-7).
  const dateFormat = new Intl.DateTimeFormat(locale === "hi" ? "hi-IN" : "en-IN", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Kolkata" });
  const when = (iso: string) => dateFormat.format(new Date(iso));

  return (
    <section aria-labelledby="confirmation-heading" className="confirmation">
      <h1 id="confirmation-heading" tabIndex={-1} ref={heading}>
        {state.kind === "ready" ? t("heading") : state.kind === "notFound" ? t("notFoundTitle") : state.kind === "error" ? t("errorTitle") : t("title")}
      </h1>

      {state.kind === "loading" ? <p role="status">{t("loading")}</p> : null}

      {state.kind === "notFound" ? (
        <div className="notice">
          <p>{t("notFoundBody")}</p>
          <Link href="/search">{t("continueShopping")}</Link>
        </div>
      ) : null}

      {state.kind === "error" ? (
        <div role="alert" className="notice">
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

      {state.kind === "ready" ? <Details order={state.order} money={money} statusText={statusText} when={when} /> : null}
    </section>
  );
}

function Details({
  order,
  money,
  statusText,
  when,
}: {
  order: Order;
  money: (paise: number) => string;
  statusText: (status: string) => string;
  when: (iso: string) => string;
}) {
  const t = useTranslations("Confirmation");
  const { totals, payment, address, contact } = order;
  const itemCount = order.shipments.reduce((sum, s) => sum + s.lines.reduce((n, l) => n + l.quantity, 0), 0);
  return (
    <>
      <div className="notice order-number">
        <p>
          {t("orderIdLabel")}: <strong className="order-id">{order.orderId}</strong>
        </p>
        <p className="muted">{t("orderIdHint")}</p>
        <p>{t("placedOn", { date: when(order.placedAt) })}</p>
        <p>{t("statusLabel", { status: statusText(order.status) })}</p>
      </div>

      <section aria-labelledby="payment-heading">
        <h2 id="payment-heading">{t("paymentHeading")}</h2>
        <p>{t(`payment_${payment.method}`, { amount: money(totals.totalPaise) })}</p>
        {payment.method !== "COD" ? <p className="muted">{t("demoPayment")}</p> : null}
      </section>

      <section aria-labelledby="delivery-heading">
        <h2 id="delivery-heading">{t("deliveryHeading")}</h2>
        <address>
          {contact.name}
          <br />
          {address.line1}
          <br />
          {address.line2 ? (
            <>
              {address.line2}
              <br />
            </>
          ) : null}
          {address.landmark ? (
            <>
              {address.landmark}
              <br />
            </>
          ) : null}
          {address.city}, {address.state}
          <br />
          {t("pinLine", { pin: address.pin })}
        </address>
        <p>{t("phoneLine", { phone: contact.phone })}</p>
        <p>{t("emailLine", { email: contact.email })}</p>
      </section>

      <section aria-labelledby="shipments-heading">
        <h2 id="shipments-heading">{t("shipmentsHeading")}</h2>
        {order.shipments.length > 1 ? <p className="muted">{t("shipmentsNote")}</p> : null}
        {order.shipments.map((shipment) => (
          <section key={shipment.sellerId} aria-labelledby={`ship-${shipment.sellerId}`} className="cart-shipment">
            <h3 id={`ship-${shipment.sellerId}`}>{t("shipmentFrom", { seller: shipment.sellerName })}</h3>
            <p>{t("shipmentStatus", { status: statusText(shipment.status) })}</p>
            <ul className="cart-lines" aria-label={t("shipmentFrom", { seller: shipment.sellerName })}>
              {shipment.lines.map((line) => (
                <ShipmentLine key={line.variantId} line={line} money={money} />
              ))}
            </ul>
            <p className="shipment-delivery">
              <strong>{shipment.deliveryChargePaise === 0 ? t("freeDelivery") : t("deliveryCharge", { amount: money(shipment.deliveryChargePaise) })}</strong>
              {" · "}
              {t("shipmentTotal", { amount: money(shipment.totalPaise) })}
            </p>
            <h4>{t("historyLabel")}</h4>
            <ol className="status-history">
              {shipment.events.map((event) => (
                <li key={`${event.status}-${event.at}`}>{t("eventLine", { status: statusText(event.status), time: when(event.at) })}</li>
              ))}
            </ol>
          </section>
        ))}
      </section>

      <section aria-labelledby="price-heading" className="cart-summary">
        <h2 id="price-heading">{t("summaryHeading")}</h2>
        <dl>
          <div>
            <dt>{t("summaryItems", { count: itemCount })}</dt>
            <dd>{money(totals.mrpTotalPaise)}</dd>
          </div>
          {totals.productDiscountPaise > 0 ? (
            <div>
              <dt>{t("summaryDiscount")}</dt>
              <dd>−{money(totals.productDiscountPaise)}</dd>
            </div>
          ) : null}
          {order.coupon && totals.couponDiscountPaise > 0 ? (
            <div>
              <dt>{t("summaryCoupon", { code: order.coupon.code })}</dt>
              <dd>−{money(totals.couponDiscountPaise)}</dd>
            </div>
          ) : null}
          <div>
            <dt>{t("summaryDelivery")}</dt>
            <dd>{totals.deliveryPaise === 0 ? t("free") : money(totals.deliveryPaise)}</dd>
          </div>
          <div className="summary-total">
            <dt>{t("summaryTotal")}</dt>
            <dd>{money(totals.totalPaise)}</dd>
          </div>
        </dl>
      </section>

      <p>
        <Link href="/search">{t("continueShopping")}</Link>
      </p>
    </>
  );
}

function ShipmentLine({ line, money }: { line: OrderLine; money: (paise: number) => string }) {
  const t = useTranslations("Confirmation");
  const variant = [line.size, line.colour].filter(Boolean).join(", ");
  return (
    <li className="cart-line">
      <div className="cart-line-image">
        {isShowableImage(line.imageUrl ?? null) ? <Image src={line.imageUrl as string} alt="" width={72} height={72} sizes="4.5rem" /> : null}
      </div>
      <div className="cart-line-body">
        <h4 className="cart-line-title">{line.title}</h4>
        {variant ? <p className="muted">{variant}</p> : null}
        <p>
          {t("lineQuantity", { count: line.quantity })} · {t("lineUnit", { amount: money(line.unitPricePaise) })} · <strong>{money(line.linePricePaise)}</strong>
        </p>
        <p className="muted">{line.returnWindowDays > 0 ? t("returnWindow", { days: line.returnWindowDays }) : t("notReturnable")}</p>
      </div>
    </li>
  );
}
