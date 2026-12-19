import { describe, expect, it } from "vitest";
import en from "../../messages/en.json";
import hi from "../../messages/hi.json";

type Tree = { [key: string]: string | Tree };

/** Flattens {"Home": {"title": "x"}} to {"Home.title": "x"}. */
function flatten(tree: Tree, prefix = ""): Record<string, string> {
  return Object.entries(tree).reduce<Record<string, string>>((acc, [key, value]) => {
    const path = prefix ? `${prefix}.${key}` : key;
    return typeof value === "string" ? { ...acc, [path]: value } : { ...acc, ...flatten(value, path) };
  }, {});
}

/** Names that are the same in every language on purpose. */
const SAME_IN_ALL_LANGUAGES = new Set(["Metadata.siteName"]);

const english = flatten(en);
const hindi = flatten(hi);

/** ICU placeholders like {q} and {year}. */
const placeholders = (s: string) => [...s.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();

// NFR-7: the English and Hindi interface text must stay in step.
describe("translations", () => {
  it("Hindi has exactly the same keys as English", () => {
    expect(Object.keys(hindi).sort()).toEqual(Object.keys(english).sort());
  });

  it("has no empty text", () => {
    for (const [key, value] of [...Object.entries(english), ...Object.entries(hindi)]) {
      expect(value.trim(), key).not.toBe("");
    }
  });

  it("Hindi uses the same placeholders as English, so values are never lost", () => {
    for (const key of Object.keys(english)) {
      expect(placeholders(hindi[key]), key).toEqual(placeholders(english[key]));
    }
  });

  it("every Hindi text is actually translated", () => {
    for (const key of Object.keys(english)) {
      if (SAME_IN_ALL_LANGUAGES.has(key)) continue;
      expect(hindi[key], `${key} is still English`).not.toBe(english[key]);
      // Devanagari block: U+0900 to U+097F
      expect(hindi[key], `${key} has no Hindi characters`).toMatch(/[\u0900-\u097F]/);
    }
  });
});
