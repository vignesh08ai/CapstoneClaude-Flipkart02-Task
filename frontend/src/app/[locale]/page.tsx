import { connection } from "next/server";
import { setRequestLocale } from "next-intl/server";
import HomeSections from "@/components/HomeSections";
import { requireLocale } from "@/i18n/locale";
import { loadHome } from "@/lib/home";

type Props = { params: Promise<{ locale: string }> };

/**
 * The landing page (decision D-44). It is rendered when a visitor asks (`connection()`), not built ahead of time: it
 * shows products, and a page built while the shop is down would keep showing the failure message until it was rebuilt,
 * and `next build` would need the backend. What is reused is the shop's answer: the lists are kept for 5 minutes by
 * Next.js's data cache (src/lib/home.ts), so a busy home page costs the backend two searches per 5 minutes per
 * language, and a failed answer is never kept.
 */
export default async function HomePage({ params }: Props) {
  await connection();
  const locale = requireLocale((await params).locale);
  setRequestLocale(locale);
  return <HomeSections sections={await loadHome(locale)} />;
}
