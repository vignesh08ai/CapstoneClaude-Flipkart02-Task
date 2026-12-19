import { useLocale, useTranslations } from "next-intl";
import Image from "next/image";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import { isShowableImage, type ProductSummary } from "@/lib/catalogue";
import { formatPaise } from "@/lib/money";

/** One product in the results list. All text is rendered by React, so it is escaped. */
export default function ProductCard({ product }: { product: ProductSummary }) {
  const t = useTranslations("Search");
  const locale = useLocale() as AppLocale;
  const discounted = product.discountPercent > 0 && product.mrpPaise > product.pricePaise;

  return (
    <li className="product-card">
      <div className="product-image">
        {isShowableImage(product.imageUrl) ? (
          // The picture is decorative: the title next to it already names the product.
          <Image src={product.imageUrl} alt="" width={300} height={300} sizes="(min-width: 48rem) 16rem, 45vw" />
        ) : (
          <span className="muted">{t("noImage")}</span>
        )}
      </div>
      <h3 className="product-title">
        {/* One link per card: its ::after covers the whole card (see globals.css), so the picture and the text are all clickable. */}
        <Link href={`/products/${product.id}`}>{product.title}</Link>
      </h3>
      <p className="product-brand muted">{product.brand}</p>
      <p className="product-price">
        <strong>{formatPaise(product.pricePaise, locale)}</strong>
        {discounted ? (
          <>
            {" "}
            <s className="muted">
              <span className="visually-hidden">{t("mrp", { amount: "" })}</span>
              {formatPaise(product.mrpPaise, locale)}
            </s>{" "}
            <span className="discount">{t("percentOff", { percent: product.discountPercent })}</span>
          </>
        ) : null}
      </p>
      <p className="product-rating">
        {product.ratingCount > 0 ? (
          <>
            <span aria-hidden="true">★ {product.avgRating.toFixed(1)} ({product.ratingCount})</span>
            <span className="visually-hidden">
              {t("ratingSummary", { rating: product.avgRating.toFixed(1), count: product.ratingCount })}
            </span>
          </>
        ) : (
          <span className="muted">{t("noRatings")}</span>
        )}
      </p>
      {product.inStock ? null : <p className="out-of-stock">{t("outOfStock")}</p>}
    </li>
  );
}
