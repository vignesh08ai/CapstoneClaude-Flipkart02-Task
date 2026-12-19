import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterEach, expect } from "vitest";
import * as axeMatchers from "vitest-axe/matchers";
import { resetCartCount } from "@/lib/cart";

// Adds expect(...).toHaveNoViolations() for accessibility checks. Registered explicitly because the
// package's own "extend-expect" entry point does not work with Vitest 5; types are in vitest-axe.d.ts.
expect.extend(axeMatchers);

// jsdom has no canvas. Without this it prints "Not implemented: HTMLCanvasElement.getContext" whenever the
// accessibility scanner tries a canvas-based check. Returning null makes the scanner skip those checks quietly.
if (typeof HTMLCanvasElement !== "undefined") {
  HTMLCanvasElement.prototype.getContext = () => null;
}

afterEach(() => {
  cleanup();
  // The header's cart count is shared state; every test starts without one.
  resetCartCount();
});
