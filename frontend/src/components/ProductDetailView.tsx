import { useLocale, useTranslations } from "next-intl";
import Image from "next/image";
import { Link } from "@/i18n/navigation";
import type { AppLocale } from "@/i18n/routing";
import { isShowableImage, pickVariant, type ProductDetail, type ProductVariant } from "@/lib/catalogue";
import { formatPaise } from "@/lib/money";

interface Props {
  /** Undefined when the backend could not be reached. */
  product?: ProductDetail;
  /** The id in the address, used for the retry link when there is no product. */
  productId: number;
  /** The variant asked for in the address (?variant=). An unknown one falls back to the default. */
  variantId?: number;
}

const detailLink = (productId: number, variantId?: number) => ({
  pathname: `/products/${productId}`,
  query: variantId === undefined ? {} : { variant: String(variantId) },
});

/** "M, Blue", "M" or "Blue"; undefined when the variant has neither (a product sold in one form). */
function variantLabel(v: ProductVariant): string | undefined {
  return [v.size, v.colour].filter(Boolean).join(", ") || undefined;
}

/** The whole product page body (FR-1.4 to FR-1.6). All text is rendered by React, so it is escaped. */
export default function ProductDetailView({ product, productId, variantId }: Props) {
  const t = useTranslations("Product");
  const locale = useLocale() as AppLocale;

  if (!product) {
    return (
      <section role="alert" className="notice">
        <h1>{t("errorTitle")}</h1>
        <p>{t("errorBody")}</p>
        <Link href={detailLink(productId, variantId)}>{t("tryAgain")}</Link>
      </section>
    );
  }

  const variant = pickVariant(product.variants, variantId);
  const showable = product.images.filter((i) => isShowableImage(i.url));
  const discounted = variant !== undefined && variant.discountPercent > 0 && variant.mrpPaise > variant.pricePaise;
  const choices = product.variants.filter((v) => variantLabel(v));

  return (
    <article className="product-detail" aria-labelledby="product-title">
      <nav aria-label={t("breadcrumb")} className="muted">
        <Link href={{ pathname: "/search", query: { category: product.category.slug } }}>{product.category.name}</Link>
      </nav>
      <h1 id="product-title">{product.title}</h1>
      <p className="muted">
        {t("byBrand", { brand: product.brand })}
        {" · "}
        {t("soldBy", { seller: product.seller.name })}
      </p>

      <div className="detail-layout">
        <section aria-labelledby="gallery-heading" className="detail-gallery">
          <h2 id="gallery-heading" className="visually-hidden">
            {t("images")}
          </h2>
          {showable.length > 0 ? (
            <ul className="gallery-list">
              {showable.map((image, index) => (
                <li key={`${index}-${image.url}`}>
                  <Image
                    src={image.url}
                    alt={image.alt || product.title}
                    width={index === 0 ? 600 : 150}
                    height={index === 0 ? 600 : 150}
                    sizes={index === 0 ? "(min-width: 48rem) 28rem, 90vw" : "6rem"}
                    priority={index === 0}
                  />
                </li>
              ))}
            </ul>
          ) : (
            <p className="product-image muted">{t("noImage")}</p>
          )}
        </section>

        <section aria-labelledby="buy-heading" className="detail-buy">
          <h2 id="buy-heading" className="visually-hidden">
            {t("buying")}
          </h2>
          {product.ratingCount > 0 ? (
            <p>
              <span aria-hidden="true">★ {product.avgRating.toFixed(1)} ({product.ratingCount})</span>
              <span className="visually-hidden">
                {t("ratingSummary", { rating: product.avgRating.toFixed(1), count: product.ratingCount })}
              </span>
            </p>
          ) : (
            <p className="muted">{t("noRatings")}</p>
          )}

          {variant ? (
            <>
              <p className="product-price detail-price">
                <strong>{formatPaise(variant.pricePaise, locale)}</strong>
                {discounted ? (
                  <>
                    {" "}
                    <s className="muted">
                      <span className="visually-hidden">{t("mrp", { amount: "" })}</span>
                      {formatPaise(variant.mrpPaise, locale)}
                    </s>{" "}
                    <span className="discount">{t("percentOff", { percent: variant.discountPercent })}</span>
                  </>
                ) : null}
              </p>

              {choices.length > 0 ? (
                <nav aria-labelledby="variants-heading" className="variant-picker">
                  <h2 id="variants-heading">{t("chooseVariant")}</h2>
                  <ul className="variant-list">
                    {choices.map((v) => (
                      <li key={v.id}>
                        <Link
                          href={detailLink(product.id, v.id)}
                          scroll={false}
                          aria-current={v.id === variant.id ? "true" : undefined}
                          className={v.id === variant.id ? "variant-link selected" : "variant-link"}
                        >
                          {variantLabel(v)}
                          {v.inStock ? null : <span className="out-of-stock"> ({t("outOfStock")})</span>}
                        </Link>
                      </li>
                    ))}
                  </ul>
                </nav>
              ) : null}

              <p className={variant.inStock ? "stock" : "stock out-of-stock"}>
                {variant.inStock ? (variant.lowStock ? t("lowStock") : t("inStock")) : t("outOfStock")}
              </p>

              {/* FR-1.6: a sold-out variant can never be added. The cart itself is task T17, so the button is off for every variant for now. */}
              <button type="button" disabled aria-describedby="cart-note" className="add-to-cart">
                {t("addToCart")}
              </button>
              <p id="cart-note" className="muted">
                {variant.inStock ? t("cartSoon") : t("cannotAddOutOfStock")}
              </p>
            </>
          ) : (
            <p className="out-of-stock">{t("outOfStock")}</p>
          )}

          <p>{product.returnable ? t("returnable", { days: product.returnWindowDays }) : t("notReturnable")}</p>
        </section>
      </div>

      {product.description ? (
        <section aria-labelledby="description-heading">
          <h2 id="description-heading">{t("description")}</h2>
          <p>{product.description}</p>
        </section>
      ) : null}

      {product.specs.length > 0 ? (
        <section aria-labelledby="specs-heading">
          <h2 id="specs-heading">{t("specifications")}</h2>
          <dl className="spec-list">
            {product.specs.map((s, index) => (
              <div key={`${index}-${s.name}`}>
                <dt>{s.name}</dt>
                <dd>{s.value}</dd>
              </div>
            ))}
          </dl>
        </section>
      ) : null}

      <section aria-labelledby="seller-heading">
        <h2 id="seller-heading">{t("seller")}</h2>
        <p>{product.seller.name}</p>
      </section>
    </article>
  );
}
