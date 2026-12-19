import { useLocale, useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { RATING_CHOICES, hasActiveFilters, type SearchFilters, type SearchResponse } from "@/lib/catalogue";

/**
 * Filters and sorting as a plain GET form: it works without JavaScript and every choice lives in the URL,
 * so a filtered page can be bookmarked and shared. Prices are typed in whole rupees.
 */
export default function FilterPanel({ filters, facets }: { filters: SearchFilters; facets?: SearchResponse["facets"] }) {
  const t = useTranslations("Search");
  const locale = useLocale();
  const sort = filters.sort ?? "relevance";

  return (
    <form className="filter-panel" action={`/${locale}/search`} method="get" aria-labelledby="filters-heading">
      <h2 id="filters-heading">{t("filtersHeading")}</h2>
      {filters.q ? <input type="hidden" name="q" value={filters.q} /> : null}

      <div className="field">
        <label htmlFor="sort">{t("sortLabel")}</label>
        <select id="sort" name="sort" defaultValue={sort}>
          <option value="relevance">{t("sortRelevance")}</option>
          <option value="price_asc">{t("sortPriceAsc")}</option>
          <option value="price_desc">{t("sortPriceDesc")}</option>
          <option value="rating">{t("sortRating")}</option>
          <option value="newest">{t("sortNewest")}</option>
        </select>
      </div>

      {facets && facets.categories.length > 0 ? (
        <fieldset>
          <legend>{t("filterCategory")}</legend>
          {facets.categories.map((c) => (
            <label key={c.slug} className="choice">
              <input type="checkbox" name="category" value={c.slug} defaultChecked={filters.category.includes(c.slug)} />
              {c.name} ({c.count})
            </label>
          ))}
        </fieldset>
      ) : null}

      {facets && facets.brands.length > 0 ? (
        <fieldset>
          <legend>{t("filterBrand")}</legend>
          {facets.brands.map((b) => (
            <label key={b.id} className="choice">
              <input type="checkbox" name="brand" value={b.id} defaultChecked={filters.brand.includes(b.id)} />
              {b.name} ({b.count})
            </label>
          ))}
        </fieldset>
      ) : null}

      <fieldset>
        <legend>{t("filterPrice")}</legend>
        <label htmlFor="minPrice">{t("minPrice")}</label>
        <input id="minPrice" name="minPrice" type="number" inputMode="numeric" min={0} step={1} defaultValue={filters.minPrice} />
        <label htmlFor="maxPrice">{t("maxPrice")}</label>
        <input id="maxPrice" name="maxPrice" type="number" inputMode="numeric" min={0} step={1} defaultValue={filters.maxPrice} />
      </fieldset>

      <div className="field">
        <label htmlFor="minRating">{t("filterRating")}</label>
        <select id="minRating" name="minRating" defaultValue={filters.minRating === undefined ? "" : String(filters.minRating)}>
          <option value="">{t("ratingAny")}</option>
          {RATING_CHOICES.map((n) => (
            <option key={n} value={n}>
              {t("ratingAtLeast", { stars: n })}
            </option>
          ))}
        </select>
      </div>

      <div className="filter-actions">
        <button type="submit">{t("applyFilters")}</button>
        {hasActiveFilters(filters) || filters.sort ? (
          <Link href={{ pathname: "/search", query: filters.q ? { q: filters.q } : undefined }}>{t("clearFilters")}</Link>
        ) : null}
      </div>
    </form>
  );
}
