import { requireLocale } from "@/i18n/locale";
import { setRequestLocale } from "next-intl/server";
import SearchResults from "@/components/SearchResults";
import { ApiError, NetworkError } from "@/lib/api";
import { parseFilters, searchProducts, type RawParams, type SearchResponse } from "@/lib/catalogue";

type Props = {
  params: Promise<{ locale: string }>;
  searchParams: Promise<RawParams>;
};

/** Search results (FR-1.1 to FR-1.3), fetched on the server so the products are in the HTML itself. */
export default async function SearchPage({ params, searchParams }: Props) {
  const locale = requireLocale((await params).locale);
  setRequestLocale(locale);
  const parsed = parseFilters(await searchParams);
  // parseFilters already limits the keyword; this keeps the backend's 100-character limit visible at the page boundary too.
  const filters = { ...parsed, q: parsed.q?.slice(0, 100) };

  let data: SearchResponse | undefined;
  try {
    data = await searchProducts(filters, locale);
  } catch (error) {
    // Unreachable or refusing backend: show the plain-language message. Anything else is a bug and should surface.
    if (!(error instanceof NetworkError || error instanceof ApiError)) throw error;
  }
  return <SearchResults filters={filters} data={data} />;
}
