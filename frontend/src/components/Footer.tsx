import { useTranslations } from "next-intl";

export default function Footer({ year = new Date().getFullYear() }: { year?: number }) {
  const t = useTranslations("Footer");
  return (
    <footer className="site-footer">
      <div className="container">
        <p>{t("tagline")}</p>
        <p>{t("copyright", { year })}</p>
      </div>
    </footer>
  );
}
