import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { CATEGORY_SLUGS, type HomeSections as Sections } from "@/lib/home";
import type { ProductSummary } from "@/lib/catalogue";
import ProductCard from "./ProductCard";

/**
 * The home page body (T25b, decision D-44): a heading, links to the 7 categories (which need no backend), and
 * product sections using the same card as the search results. If the shop cannot be reached the categories stay
 * and a plain message with a retry link replaces the products, so the page always renders.
 */
export default function HomeSections({ sections }: { sections: Sections }) {
  const t = useTranslations("Home");
  const none = sections.topRated.length === 0 && sections.deals.length === 0 && sections.newest.length === 0;

  return (
    <>
      <h1>{t("title")}</h1>
      <p>{t("intro")}</p>

      <nav aria-labelledby="categories-heading" className="home-categories">
        <h2 id="categories-heading">{t("categoriesHeading")}</h2>
        <ul>
          {CATEGORY_SLUGS.map((slug) => (
            <li key={slug}>
              <Link href={{ pathname: "/search", query: { category: slug } }}>{t(`category_${slug}`)}</Link>
            </li>
          ))}
        </ul>
      </nav>

      {sections.unavailable ? (
        <section role="alert" className="notice">
          <h2>{t("unavailableTitle")}</h2>
          <p>{t("unavailableBody")}</p>
          <Link href="/">{t("tryAgain")}</Link>
        </section>
      ) : none ? (
        <p className="muted">{t("emptyBody")}</p>
      ) : (
        <>
          <Section id="top-rated" title={t("topRated")} products={sections.topRated} more={{ label: t("seeTopRated"), query: { sort: "rating" } }} />
          <Section id="deals" title={t("deals")} note={t("dealsNote")} products={sections.deals} />
          <Section id="newest" title={t("newest")} products={sections.newest} more={{ label: t("seeNewest"), query: { sort: "newest" } }} />
          <p>
            <Link href="/search">{t("seeAll")}</Link>
          </p>
        </>
      )}
    </>
  );
}

function Section({
  id,
  title,
  note,
  products,
  more,
}: {
  id: string;
  title: string;
  note?: string;
  products: ProductSummary[];
  more?: { label: string; query: Record<string, string> };
}) {
  if (products.length === 0) return null;
  return (
    <section aria-labelledby={`${id}-heading`} className="home-section">
      <h2 id={`${id}-heading`}>{title}</h2>
      {note ? <p className="muted">{note}</p> : null}
      <ul className="product-grid">
        {products.map((p) => (
          <ProductCard key={p.id} product={p} />
        ))}
      </ul>
      {more ? (
        <p>
          <Link href={{ pathname: "/search", query: more.query }}>{more.label}</Link>
        </p>
      ) : null}
    </section>
  );
}
