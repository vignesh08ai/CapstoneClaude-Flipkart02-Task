import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import CartLink from "./CartLink";
import LanguageSwitcher from "./LanguageSwitcher";
import SearchForm from "./SearchForm";

export default function Header() {
  const t = useTranslations();
  return (
    <header className="site-header">
      <div className="container header-inner">
        <Link href="/" className="brand" aria-label={t("Common.homeLink")}>
          {t("Metadata.siteName")}
        </Link>
        <SearchForm />
        <CartLink />
        <LanguageSwitcher />
      </div>
    </header>
  );
}
