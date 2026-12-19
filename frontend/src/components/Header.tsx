import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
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
        <Link href="/cart" className="cart-link">
          {t("Common.cartLink")}
        </Link>
        <LanguageSwitcher />
      </div>
    </header>
  );
}
