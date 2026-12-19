import type { AppLocale } from "@/i18n/routing";

const formatters = new Map<string, Intl.NumberFormat>();

const HUNDRED = BigInt(100);

function formatter(locale: AppLocale, fractionDigits: 0 | 2): Intl.NumberFormat {
  const key = `${locale}:${fractionDigits}`;
  let f = formatters.get(key);
  if (!f) {
    f = new Intl.NumberFormat(locale === "hi" ? "hi-IN" : "en-IN", {
      style: "currency",
      currency: "INR",
      minimumFractionDigits: fractionDigits,
      maximumFractionDigits: fractionDigits,
    });
    formatters.set(key, f);
  }
  return f;
}

/**
 * Formats an amount in paise as Indian rupees with Indian digit grouping (NFR-7):
 * 129900 gives "₹1,299", 12950 gives "₹129.50", 10000000 gives "₹1,00,000".
 *
 * The API always sends integer paise, so a fractional or unsafe number means a bug upstream
 * and is rejected rather than silently rounded.
 */
export function formatPaise(paise: number, locale: AppLocale = "en"): string {
  if (!Number.isSafeInteger(paise)) {
    throw new RangeError(`Amount must be an integer number of paise, got ${paise}`);
  }
  const whole = paise % 100 === 0;
  // Work from whole numbers, not paise / 100: dividing in floating point cannot represent every paisa once
  // an amount passes about ten trillion rupees, which would silently print the wrong last digit. Intl accepts
  // an exact decimal string (modern browsers and Node), so the digits come out exactly as the API sent them.
  const negative = paise < 0;
  const abs = BigInt(Math.abs(paise));
  const rupees = `${negative ? "-" : ""}${abs / HUNDRED}`;
  const exact = whole ? rupees : `${rupees}.${(abs % HUNDRED).toString().padStart(2, "0")}`;
  return formatter(locale, whole ? 0 : 2).format(exact as `${number}`);
}
