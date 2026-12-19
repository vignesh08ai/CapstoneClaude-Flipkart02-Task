import { describe, expect, it } from "vitest";
import { requireLocale } from "./locale";

describe("requireLocale", () => {
  it.each(["en", "hi"])("accepts the supported language %s", (locale) => {
    expect(requireLocale(locale)).toBe(locale);
  });

  it.each(["fr", "EN", "en-US", "", "../etc", "<script>", "hi "])("shows the 404 page for %j", (bad) => {
    // Next's notFound() works by throwing a special error that Next turns into the 404 page.
    expect(() => requireLocale(bad)).toThrow(expect.objectContaining({ digest: expect.stringContaining("404") }));
  });
});
