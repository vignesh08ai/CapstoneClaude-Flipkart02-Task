import { defineRouting } from "next-intl/routing";

/**
 * Supported languages (NFR-7). Every URL carries its language ("/en/...", "/hi/..."), so a page
 * is always shareable in the language it was seen in and search engines can index both.
 */
export const routing = defineRouting({
  locales: ["en", "hi"],
  defaultLocale: "en",
  localePrefix: "always",
});

export type AppLocale = (typeof routing.locales)[number];

/** Language names shown in their own language, so they are never translated. */
export const LOCALE_NAMES: Record<AppLocale, string> = {
  en: "English",
  hi: "हिन्दी",
};
