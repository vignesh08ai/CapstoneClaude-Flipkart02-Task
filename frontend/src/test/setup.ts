import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterEach, expect } from "vitest";
import * as axeMatchers from "vitest-axe/matchers";

// Adds expect(...).toHaveNoViolations() for accessibility checks. Registered explicitly because the
// package's own "extend-expect" entry point does not work with Vitest 5; types are in vitest-axe.d.ts.
expect.extend(axeMatchers);

afterEach(() => {
  cleanup();
});
