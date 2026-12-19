import "vitest";

// vitest-axe 0.1.0 ships types for an older Vitest. This declares the one matcher we use
// (added at runtime by "vitest-axe/extend-expect" in setup.ts) so tests type-check on Vitest 5.
interface AxeMatchers {
  toHaveNoViolations(): void;
}

declare module "vitest" {
  // The type parameter must match Vitest's own declaration for the merge to work.
  // eslint-disable-next-line @typescript-eslint/no-explicit-any, @typescript-eslint/no-empty-object-type, @typescript-eslint/no-unused-vars
  interface Assertion<T = any> extends AxeMatchers {}
  // eslint-disable-next-line @typescript-eslint/no-empty-object-type
  interface AsymmetricMatchersContaining extends AxeMatchers {}
}
