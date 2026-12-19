import { useTranslations } from "next-intl";
import { requireLocale } from "@/i18n/locale";
import { setRequestLocale } from "next-intl/server";
import { use } from "react";

type Props = {
  params: Promise<{ locale: string }>;
  searchParams: Promise<{ q?: string | string[] }>;
};

/** Placeholder: the real results list and filters are task T13. */
export default function SearchPage({ params, searchParams }: Props) {
  setRequestLocale(requireLocale(use(params).locale));
  const { q } = use(searchParams);
  const query = (Array.isArray(q) ? q[0] : q)?.trim().slice(0, 100);
  const t = useTranslations("Search");

  return (
    <>
      <h1>{t("heading")}</h1>
      {/* React escapes the text; the keyword is never inserted as HTML. */}
      {query ? <p>{t("youSearchedFor", { q: query })}</p> : null}
      <p className="muted">{t("comingSoon")}</p>
    </>
  );
}
