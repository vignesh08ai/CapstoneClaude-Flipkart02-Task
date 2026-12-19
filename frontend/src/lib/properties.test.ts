import { describe, expect, it } from "vitest";
import { buildUrl } from "./api";
import { formatPaise } from "./money";
import { toQuery } from "./query";

/**
 * Property tests (NFR-7: rupee formatting and Indian digit grouping). Instead of a handful of examples, check a rule against thousands of generated values and
 * compare with a separate, simple calculation. The generator is seeded, so a failure repeats exactly.
 */

/** Small deterministic random number generator (mulberry32). */
function random(seed: number) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Independent way to format paise: pure string and BigInt work, no Intl, written from the Indian grouping rule. */
const ZERO = BigInt(0);
const HUNDRED = BigInt(100);

function indianRupees(paise: bigint): string {
  const negative = paise < ZERO;
  const abs = negative ? -paise : paise;
  const rupees = (abs / HUNDRED).toString();
  const rest = (abs % HUNDRED).toString().padStart(2, "0");
  let grouped: string;
  if (rupees.length <= 3) grouped = rupees;
  else {
    const last3 = rupees.slice(-3);
    let head = rupees.slice(0, -3);
    const parts: string[] = [];
    while (head.length > 2) {
      parts.unshift(head.slice(-2));
      head = head.slice(0, -2);
    }
    if (head) parts.unshift(head);
    grouped = `${parts.join(",")},${last3}`;
  }
  return `${negative ? "-" : ""}₹${grouped}${rest === "00" ? "" : `.${rest}`}`;
}

describe("formatPaise (property tests)", () => {
  const rand = random(20261219);
  // from tiny amounts to ridiculous ones, including every magnitude boundary
  const amounts = [
    ...Array.from({ length: 3000 }, () => Math.floor(rand() * 10 ** (1 + Math.floor(rand() * 14)))),
    0, 1, 9, 10, 99, 100, 101, 999, 1000, 99999, 100000, 9999999, 10000000, 99999999, 100000000, 999999999999, Number.MAX_SAFE_INTEGER,
  ];

  it("agrees with an independent calculation for every amount (both languages)", () => {
    for (const paise of amounts) {
      for (const locale of ["en", "hi"] as const) {
        expect(formatPaise(paise, locale), `${paise} paise in ${locale}`).toBe(indianRupees(BigInt(paise)));
      }
    }
  });

  it("is exact: reading the text back gives the same number of paise", () => {
    for (const paise of amounts) {
      const text = formatPaise(paise);
      const [rupees, fraction = "00"] = text.replace("₹", "").replace(/,/g, "").split(".");
      expect(BigInt(rupees) * HUNDRED + BigInt(fraction), text).toBe(BigInt(paise));
    }
  });

  it("shows paise only when there are some, and always exactly two digits", () => {
    for (const paise of amounts) {
      const text = formatPaise(paise);
      if (paise % 100 === 0) expect(text, text).not.toContain(".");
      else expect(text, text).toMatch(/\.\d{2}$/);
    }
  });

  it("keeps the sign for refunds and adjustments", () => {
    for (const paise of amounts.filter((p) => p > 0).slice(0, 500)) {
      expect(formatPaise(-paise)).toBe(`-${formatPaise(paise)}`);
    }
  });

  it("always uses Indian digit grouping: a last group of three, then groups of two (lakh, crore)", () => {
    for (const paise of amounts) {
      const rupees = formatPaise(paise).replace("₹", "").split(".")[0];
      expect(rupees, formatPaise(paise)).toMatch(/^(\d{1,3}|\d{1,2}(,\d{2})*,\d{3})$/);
    }
  });

  it("never shows a Western grouping such as 1,000,000", () => {
    for (const paise of amounts.filter((p) => p >= 100_000_000)) expect(formatPaise(paise)).not.toMatch(/\d,\d{3},\d{3}/);
  });
});

describe("buildUrl (property tests)", () => {
  const rand = random(42);
  const pieces = ["a", "kurta", "कुर्ता", "100%", "a&b", "x=y", "#frag", "?q", "sp ace", "\u{1F600}", "é", "+", "/", "\\", "'", '"', "<>", "%00", "\u202e", "ｓｈｉｒｔ", "a".repeat(200)];
  const text = () => Array.from({ length: 1 + Math.floor(rand() * 4) }, () => pieces[Math.floor(rand() * pieces.length)]).join("");

  it("every parameter survives the round trip through the address exactly, whatever characters it contains", () => {
    for (let i = 0; i < 1500; i++) {
      const params: Record<string, string | number | boolean | (string | number)[]> = {};
      const expected = new Map<string, string[]>();
      for (let k = 0; k < 1 + Math.floor(rand() * 5); k++) {
        const key = `k${k}`;
        const choice = rand();
        if (choice < 0.5) {
          const value = text();
          params[key] = value;
          expected.set(key, [value]);
        } else if (choice < 0.7) {
          const value = Math.floor(rand() * 1e9);
          params[key] = value;
          expected.set(key, [String(value)]);
        } else if (choice < 0.8) {
          const value = rand() < 0.5;
          params[key] = value;
          expected.set(key, [String(value)]);
        } else {
          const list = Array.from({ length: 1 + Math.floor(rand() * 4) }, () => (rand() < 0.5 ? text() : Math.floor(rand() * 1000)));
          params[key] = list;
          expected.set(key, list.map(String));
        }
      }
      const url = buildUrl("/api/v1/products", params, "");
      expect(url.startsWith("/api/v1/products")).toBe(true);
      const parsed = new URL(url, "http://example.test");
      expect(parsed.pathname).toBe("/api/v1/products");
      expect(parsed.hash, "nothing may leak into the fragment").toBe("");
      for (const [key, values] of expected) expect(parsed.searchParams.getAll(key), `${key} in ${url}`).toEqual(values);
      expect([...new Set(parsed.searchParams.keys())].sort()).toEqual([...expected.keys()].sort());
    }
  });

  it("never lets a value change which parameters exist (no injection through & or #)", () => {
    for (const nasty of ["a&admin=true", "a#b", "x=1&y=2", "%26admin%3Dtrue", "\n&z=1"]) {
      const parsed = new URL(buildUrl("/p", { q: nasty }, ""), "http://example.test");
      expect([...parsed.searchParams.keys()]).toEqual(["q"]);
      expect(parsed.searchParams.get("q")).toBe(nasty);
    }
  });

  it("skips empty values: undefined, null and empty text", () => {
    expect(buildUrl("/p", { a: undefined, b: null, c: "", d: 0, e: false }, "")).toBe("/p?d=0&e=false");
  });
});

describe("toQuery (property tests)", () => {
  const rand = random(7);

  it("is the exact inverse of building search parameters, for repeated and special values", () => {
    const values = ["a", "b", "कुर्ता", "100%", "x y", "", "&", "="];
    for (let i = 0; i < 1000; i++) {
      const original = new URLSearchParams();
      for (let k = 0; k < Math.floor(rand() * 6); k++) original.append(`k${Math.floor(rand() * 3)}`, values[Math.floor(rand() * values.length)]);
      const query = toQuery(original);
      if (original.size === 0) {
        expect(query).toBeUndefined();
        continue;
      }
      const rebuilt = new URLSearchParams();
      for (const [key, value] of Object.entries(query!)) for (const v of Array.isArray(value) ? value : [value]) rebuilt.append(key, v);
      // same values per key, in the same order
      for (const key of new Set(original.keys())) expect(rebuilt.getAll(key)).toEqual(original.getAll(key));
      expect(rebuilt.size).toBe(original.size);
    }
  });
});
