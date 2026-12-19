import { apiGet, type QueryValue } from "./api";
import type { AppLocale } from "@/i18n/routing";

/** Response of GET /api/v1/products (ProductSearchResponse in the backend). Prices are integer paise. */
export interface ProductSummary {
  id: number;
  title: string;
  brand: string;
  categorySlug: string;
  imageUrl: string | null;
  pricePaise: number;
  maxPricePaise: number;
  mrpPaise: number;
  discountPercent: number;
  avgRating: number;
  ratingCount: number;
  inStock: boolean;
  returnable: boolean;
}

export interface SearchResponse {
  items: ProductSummary[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
  facets: {
    categories: { slug: string; name: string; count: number }[];
    brands: { id: number; name: string; count: number }[];
    priceRange: { minPaise: number | null; maxPaise: number | null };
  };
}

export const SORTS = ["relevance", "price_asc", "price_desc", "rating", "newest"] as const;
export type Sort = (typeof SORTS)[number];
export const RATING_CHOICES = [4, 3, 2, 1] as const;
export const PAGE_SIZE = 20;

/** What the visitor asked for, after every value has been checked. The URL uses whole rupees and page 1 as the first page. */
export interface SearchFilters {
  q?: string;
  category: string[];
  brand: number[];
  minPrice?: number;
  maxPrice?: number;
  minRating?: number;
  sort?: Sort;
  page: number;
}

export type RawParams = Record<string, string | string[] | undefined>;

const MAX_RUPEES = 10_000_000; // keeps rupees x 100 far inside the safe integer range

const all = (v: string | string[] | undefined): string[] => (v === undefined ? [] : Array.isArray(v) ? v : [v]);
const first = (v: string | string[] | undefined): string | undefined => all(v)[0];

function wholeNumber(v: string | undefined, max: number): number | undefined {
  if (v === undefined || !/^\d{1,9}$/.test(v.trim())) return undefined;
  const n = Number(v.trim());
  return n <= max ? n : undefined;
}

/**
 * Reads the URL's search parameters. Anything the backend would reject (400) is dropped here instead,
 * so a hand-edited address shows results rather than an error. Limits mirror ProductSearchRequest.
 */
export function parseFilters(raw: RawParams): SearchFilters {
  const q = first(raw.q)?.trim().slice(0, 100) || undefined;
  const category = [...new Set(all(raw.category).filter((c) => /^[a-z0-9-]{1,40}$/.test(c)))].slice(0, 10);
  const brand = [...new Set(all(raw.brand).filter((b) => /^\d{1,15}$/.test(b)).map(Number))].slice(0, 20);
  let minPrice = wholeNumber(first(raw.minPrice), MAX_RUPEES);
  let maxPrice = wholeNumber(first(raw.maxPrice), MAX_RUPEES);
  if (minPrice !== undefined && maxPrice !== undefined && minPrice > maxPrice) {
    [minPrice, maxPrice] = [maxPrice, minPrice];
  }
  const rating = wholeNumber(first(raw.minRating), 5);
  const minRating = rating !== undefined && rating >= 1 ? rating : undefined;
  const requested = first(raw.sort);
  const sort = SORTS.find((s) => s === requested);
  const page = wholeNumber(first(raw.page), 100_000);
  return { q, category, brand, minPrice, maxPrice, minRating, sort, page: page && page > 0 ? page : 1 };
}

/** The same filters as URL parameters (rupees, 1-based page), for links that keep the visitor's choices. */
export function toUrlParams(f: SearchFilters, overrides: Partial<SearchFilters> = {}): Record<string, string | string[]> {
  const m = { ...f, ...overrides };
  const out: Record<string, string | string[]> = {};
  if (m.q) out.q = m.q;
  if (m.category.length) out.category = m.category;
  if (m.brand.length) out.brand = m.brand.map(String);
  if (m.minPrice !== undefined) out.minPrice = String(m.minPrice);
  if (m.maxPrice !== undefined) out.maxPrice = String(m.maxPrice);
  if (m.minRating !== undefined) out.minRating = String(m.minRating);
  if (m.sort && m.sort !== "relevance") out.sort = m.sort;
  if (m.page > 1) out.page = String(m.page);
  return out;
}

/** Converts the checked filters to the backend's parameters. Rupees become paise by whole-number multiplication. */
export function toApiParams(f: SearchFilters, locale: AppLocale): Record<string, QueryValue> {
  return {
    q: f.q,
    category: f.category,
    brand: f.brand,
    minPricePaise: f.minPrice === undefined ? undefined : f.minPrice * 100,
    maxPricePaise: f.maxPrice === undefined ? undefined : f.maxPrice * 100,
    minRating: f.minRating,
    sort: f.sort,
    lang: locale,
    page: f.page - 1,
    size: PAGE_SIZE,
  };
}

export function searchProducts(filters: SearchFilters, locale: AppLocale): Promise<SearchResponse> {
  return apiGet<SearchResponse>("/api/v1/products", toApiParams(filters, locale), { cache: "no-store" });
}

export function hasActiveFilters(f: SearchFilters): boolean {
  return f.category.length > 0 || f.brand.length > 0 || f.minPrice !== undefined || f.maxPrice !== undefined || f.minRating !== undefined;
}

/** next/image only loads hosts listed in next.config.ts; any other address gets a text placeholder instead. */
export function isShowableImage(url: string | null | undefined): url is string {
  if (!url) return false;
  try {
    const u = new URL(url);
    return u.protocol === "https:" && u.hostname === "placehold.co";
  } catch {
    return false;
  }
}

/** Response of GET /api/v1/products/{id} (ProductDetailResponse in the backend). Prices are integer paise. */
export interface ProductVariant {
  id: number;
  sku: string;
  size: string | null;
  colour: string | null;
  pricePaise: number;
  mrpPaise: number;
  discountPercent: number;
  inStock: boolean;
  /** True when 1 to 5 units remain. The exact stock is never sent. */
  lowStock: boolean;
}

export interface ProductImage {
  url: string;
  alt: string | null;
  /** The one variant this picture belongs to; null (or absent) means it is shared by every variant (FR-1.5). */
  variantId?: number | null;
}

export interface ProductDetail {
  id: number;
  title: string;
  description: string | null;
  brand: string;
  category: { slug: string; name: string };
  seller: { id: number; name: string };
  specs: { name: string; value: string }[];
  avgRating: number;
  ratingCount: number;
  /** 0 means the product cannot be returned (FR-5.3). */
  returnWindowDays: number;
  returnable: boolean;
  images: ProductImage[];
  variants: ProductVariant[];
}

const MAX_ID = 999_999_999_999_999; // 15 digits: always a safe integer, and far inside the backend's long

/** A product or variant id from the address. Anything that is not a positive whole number gives undefined. */
export function parseId(raw: string | string[] | undefined): number | undefined {
  const value = first(raw)?.trim();
  if (value === undefined || !/^\d{1,15}$/.test(value)) return undefined;
  const n = Number(value);
  return n > 0 && n <= MAX_ID ? n : undefined;
}

/**
 * The variant to show: the one asked for in the address if it belongs to this product, otherwise the
 * cheapest one that is in stock (the API lists variants cheapest first), otherwise the first.
 */
export function pickVariant(variants: ProductVariant[], requestedId?: number): ProductVariant | undefined {
  return variants.find((v) => v.id === requestedId) ?? variants.find((v) => v.inStock) ?? variants[0];
}

/**
 * The pictures to show for a variant (FR-1.5): its own if it has any, otherwise the ones shared by all
 * variants. Another variant's pictures are never shown.
 */
export function imagesForVariant(images: ProductImage[], variantId?: number): ProductImage[] {
  const own = variantId === undefined ? [] : images.filter((i) => i.variantId === variantId);
  return own.length > 0 ? own : images.filter((i) => i.variantId == null);
}

/** Fetches one product. A 404 is thrown as an ApiError with status 404 for the page to turn into "not found". */
export function getProduct(id: number, locale: AppLocale): Promise<ProductDetail> {
  return apiGet<ProductDetail>(`/api/v1/products/${id}`, { lang: locale }, { cache: "no-store" });
}
