import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { toUrlParams, type SearchFilters, type SearchResponse } from "@/lib/catalogue";
import FilterPanel from "./FilterPanel";
import Pagination from "./Pagination";
import ProductCard from "./ProductCard";

interface Props {
  filters: SearchFilters;
  /** Undefined when the backend could not be reached. */
  data?: SearchResponse;
}

/** The whole results page body: heading, filters, product list or a message, and paging. */
export default function SearchResults({ filters, data }: Props) {
  const t = useTranslations("Search");
  const retry = { pathname: "/search", query: toUrlParams(filters) };

  return (
    <>
      <h1>{t("heading")}</h1>
      {/* React escapes the text; the keyword is never inserted as HTML. */}
      {filters.q ? <p>{t("youSearchedFor", { q: filters.q })}</p> : null}

      {!data ? (
        <section role="alert" className="notice">
          <h2>{t("errorTitle")}</h2>
          <p>{t("errorBody")}</p>
          <Link href={retry}>{t("tryAgain")}</Link>
        </section>
      ) : (
        <div className="results-layout">
          <FilterPanel filters={filters} facets={data.facets} />
          <section aria-labelledby="results-heading">
            <h2 id="results-heading" className="visually-hidden">
              {t("resultsList")}
            </h2>
            <p role="status">{t("resultsCount", { count: data.totalItems })}</p>
            {data.items.length > 0 ? (
              <>
                <ul className="product-grid">
                  {data.items.map((p) => (
                    <ProductCard key={p.id} product={p} />
                  ))}
                </ul>
                <Pagination filters={filters} totalPages={data.totalPages} />
              </>
            ) : data.totalItems > 0 ? (
              <div className="notice">
                <p>{t("pageOutOfRange")}</p>
                <Link href={{ pathname: "/search", query: toUrlParams(filters, { page: 1 }) }}>{t("firstPage")}</Link>
              </div>
            ) : (
              <div className="notice">
                <h3>{t("noResultsTitle")}</h3>
                <p>{t("noResultsBody")}</p>
              </div>
            )}
          </section>
        </div>
      )}
    </>
  );
}
