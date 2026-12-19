import { useTranslations } from "next-intl";

/** First focusable element on every page: lets keyboard and screen-reader users bypass the header (WCAG 2.4.1). */
export default function SkipLink() {
  const t = useTranslations("Common");
  return (
    <a className="skip-link" href="#main-content">
      {t("skipToContent")}
    </a>
  );
}
