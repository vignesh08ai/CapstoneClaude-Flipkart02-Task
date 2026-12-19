"use client";

import { useLocale, useTranslations } from "next-intl";
import { useSearchParams } from "next/navigation";
import { Suspense } from "react";
import { Link, usePathname } from "@/i18n/navigation";
import { LOCALE_NAMES, routing } from "@/i18n/routing";
import { toQuery, type Query } from "@/lib/query";

function LanguageLinks({ query }: { query?: Query }) {
  const current = useLocale();
  const pathname = usePathname();

  return (
    <>
      {routing.locales.map((locale) => (
        <li key={locale}>
          <Link
            href={{ pathname, query }}
            locale={locale}
            lang={locale}
            hrefLang={locale}
            aria-current={locale === current ? "true" : undefined}
          >
            {LOCALE_NAMES[locale]}
          </Link>
        </li>
      ))}
    </>
  );
}

/** Reads the search parameters, so switching language on /search?q=kurta keeps the search. */
function LanguageLinksWithQuery() {
  return <LanguageLinks query={toQuery(useSearchParams())} />;
}

/**
 * Switches language while staying on the same page and keeping the query string. Each name is
 * written in its own language. Pages are rendered ahead of time, where the query string is not
 * known yet, so the links first render without it and gain it in the browser.
 */
export default function LanguageSwitcher() {
  const t = useTranslations("Common");

  return (
    <nav aria-label={t("languageNav")}>
      <ul className="language-list">
        <Suspense fallback={<LanguageLinks />}>
          <LanguageLinksWithQuery />
        </Suspense>
      </ul>
    </nav>
  );
}
