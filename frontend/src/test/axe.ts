import { configureAxe } from "vitest-axe";

/**
 * The accessibility scanner used by the unit tests.
 *
 * It checks structure: landmarks, labels, headings, language, link names, ARIA. It cannot check
 * colour contrast, because the test browser (jsdom) has no layout or painting, so that rule is
 * switched off here instead of printing a warning on every run. Contrast has to be checked in a
 * real browser (task T38); the colours in globals.css were chosen for WCAG AA but are not machine-verified yet.
 */
export const axe = configureAxe({
  rules: { "color-contrast": { enabled: false } },
});
