"use client";

import { useLocale, useTranslations } from "next-intl";

/**
 * Header search box. A plain GET form to the search page, so it works before JavaScript loads
 * and with assistive technology. The length limit matches the backend (100 characters).
 */
export default function SearchForm() {
  const t = useTranslations("Search");
  const locale = useLocale();

  return (
    <form
      role="search"
      className="search-form"
      action={`/${locale}/search`}
      method="get"
    >
      <label htmlFor="site-search" className="visually-hidden">
        {t("label")}
      </label>
      <input
        id="site-search"
        name="q"
        type="search"
        maxLength={100}
        autoComplete="off"
        placeholder={t("placeholder")}
      />
      <button type="submit">{t("button")}</button>
    </form>
  );
}
