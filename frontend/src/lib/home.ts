import { ApiError, NetworkError, apiGet } from "./api";
import type { ProductSummary, SearchResponse } from "./catalogue";
import type { AppLocale } from "@/i18n/routing";

/**
 * What the home page shows (T25b, FR-1.1 to FR-1.3 reused; decision D-44): the 7 categories, and three product
 * sections made from the existing search API, with no backend change:
 *
 * - Top rated: the best rated products that are in stock (`sort=rating`).
 * - Biggest deals: of the 50 best rated in stock, the ones with the highest percentage off. The API has no
 *   "biggest discount" sort, so this picks from the best rated rather than from the whole catalogue.
 * - New arrivals: the newest products that are in stock (`sort=newest`).
 */
export const CATEGORY_SLUGS = [
  "fashion",
  "electronics",
  "mobiles",
  "home-furniture",
  "books",
  "beauty-personal-care",
  "grocery-perishables",
] as const;

export const SECTION_SIZE = 8;
const DEAL_POOL = 50;
/** How long the shop's answer is reused (seconds). Prices and stock on the cards are at most this old; the product page is always live. */
export const HOME_REVALIDATE_SECONDS = 300;

export interface HomeSections {
  topRated: ProductSummary[];
  deals: ProductSummary[];
  newest: ProductSummary[];
  /** True when the shop could not be reached for any of the lists. */
  unavailable: boolean;
}

/** The products with the highest percentage off first; ties keep their order (best rated first). Only discounted, in-stock products. */
export function pickDeals(products: ProductSummary[], limit = SECTION_SIZE): ProductSummary[] {
  return products
    .map((product, index) => ({ product, index }))
    .filter(({ product }) => product.inStock && product.discountPercent > 0 && product.mrpPaise > product.pricePaise)
    .sort((a, b) => b.product.discountPercent - a.product.discountPercent || a.index - b.index)
    .slice(0, limit)
    .map(({ product }) => product);
}

function list(sort: "rating" | "newest", size: number, locale: AppLocale): Promise<ProductSummary[]> {
  const params = { sort, size, page: 0, lang: locale, inStock: true };
  return apiGet<SearchResponse>("/api/v1/products", params, { revalidate: HOME_REVALIDATE_SECONDS }).then(async (reused) => {
    if (reused.items.length > 0) return reused.items;
    // An empty answer may only mean the catalogue was still being loaded when it was asked. It must never be reused for
    // 5 minutes, so an empty one is always checked again live (and costs nothing when the catalogue really is empty).
    return (await apiGet<SearchResponse>("/api/v1/products", params, { cache: "no-store" })).items;
  });
}

/**
 * Reads the lists. A list that fails is simply empty, and `unavailable` says when the shop could not be reached, so the
 * home page always renders (the build never needs the backend, and neither does a visitor whose shop is down).
 */
export async function loadHome(locale: AppLocale): Promise<HomeSections> {
  const settle = async (p: Promise<ProductSummary[]>): Promise<ProductSummary[] | undefined> => {
    try {
      return await p;
    } catch (error) {
      // Unreachable or refusing backend: show the plain message. Anything else is a bug and should surface.
      if (error instanceof NetworkError || error instanceof ApiError) return undefined;
      throw error;
    }
  };
  const [pool, newest] = await Promise.all([settle(list("rating", DEAL_POOL, locale)), settle(list("newest", SECTION_SIZE, locale))]);
  return {
    topRated: (pool ?? []).slice(0, SECTION_SIZE),
    deals: pickDeals(pool ?? []),
    newest: newest ?? [],
    unavailable: pool === undefined && newest === undefined,
  };
}
