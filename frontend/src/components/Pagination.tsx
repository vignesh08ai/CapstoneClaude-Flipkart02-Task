import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { toUrlParams, type SearchFilters } from "@/lib/catalogue";

/** Previous and next links that keep every filter. Only shown when there is more than one page. */
export default function Pagination({ filters, totalPages }: { filters: SearchFilters; totalPages: number }) {
  const t = useTranslations("Search");
  if (totalPages <= 1) return null;
  const href = (page: number) => ({ pathname: "/search", query: toUrlParams(filters, { page }) });

  return (
    <nav className="pagination" aria-label={t("paginationLabel")}>
      {filters.page > 1 ? (
        <Link href={href(filters.page - 1)} rel="prev">
          {t("previousPage")}
        </Link>
      ) : null}
      <span aria-current="page">{t("pageOf", { page: filters.page, total: totalPages })}</span>
      {filters.page < totalPages ? (
        <Link href={href(filters.page + 1)} rel="next">
          {t("nextPage")}
        </Link>
      ) : null}
    </nav>
  );
}
