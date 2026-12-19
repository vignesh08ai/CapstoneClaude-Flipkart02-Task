import { describe, expect, it } from "vitest";
import { formatPaise } from "./money";

// NFR-7: amounts are shown in rupees with Indian digit grouping.
describe("formatPaise", () => {
  it("shows whole rupees without decimals", () => {
    expect(formatPaise(129900)).toBe("₹1,299");
    expect(formatPaise(0)).toBe("₹0");
    expect(formatPaise(100)).toBe("₹1");
  });

  it("shows two decimals when there are paise", () => {
    expect(formatPaise(12950)).toBe("₹129.50");
    expect(formatPaise(5)).toBe("₹0.05");
    expect(formatPaise(99)).toBe("₹0.99");
  });

  it("uses Indian digit grouping (lakh and crore), not Western millions", () => {
    expect(formatPaise(10000000)).toBe("₹1,00,000");
    expect(formatPaise(123456700)).toBe("₹12,34,567");
    expect(formatPaise(1000000000)).toBe("₹1,00,00,000");
  });

  it("formats refunds and adjustments as negative amounts", () => {
    expect(formatPaise(-4000)).toMatch(/^-₹40$/);
  });

  it("formats the same way in Hindi (Latin digits, rupee sign)", () => {
    expect(formatPaise(10000000, "hi")).toBe("₹1,00,000");
    expect(formatPaise(12950, "hi")).toBe("₹129.50");
  });

  it("is exact for the largest realistic order values", () => {
    // 9,99,999.99 rupees: floating point must not creep in
    expect(formatPaise(99999999)).toBe("₹9,99,999.99");
  });

  it.each([1.5, NaN, Infinity, 2 ** 53])("rejects %s because the API only sends integer paise", (bad) => {
    expect(() => formatPaise(bad)).toThrow(RangeError);
  });
});
