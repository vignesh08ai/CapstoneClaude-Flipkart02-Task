import { hasLocale } from "next-intl";
import { notFound } from "next/navigation";
import { routing, type AppLocale } from "./routing";

/**
 * Turns the raw `[locale]` URL segment into a supported language, or shows the 404 page.
 * Use at the top of every page and layout so an unknown language like "/fr" never renders.
 */
export function requireLocale(value: string): AppLocale {
  if (!hasLocale(routing.locales, value)) {
    notFound();
  }
  return value;
}
