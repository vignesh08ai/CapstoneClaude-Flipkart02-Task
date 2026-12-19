import { useTranslations } from "next-intl";
import { requireLocale } from "@/i18n/locale";
import { setRequestLocale } from "next-intl/server";
import { use } from "react";

export default function HomePage({ params }: { params: Promise<{ locale: string }> }) {
  setRequestLocale(requireLocale(use(params).locale));
  const t = useTranslations("Home");

  return (
    <>
      <h1>{t("title")}</h1>
      <p>{t("intro")}</p>
      <p className="muted">{t("comingSoon")}</p>
    </>
  );
}
