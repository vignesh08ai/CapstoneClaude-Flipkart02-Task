import type { NextConfig } from "next";
import createNextIntlPlugin from "next-intl/plugin";

const withNextIntl = createNextIntlPlugin("./src/i18n/request.ts");

// The /api proxy to the backend lives in src/proxy.ts, not in rewrites() here: rewrites are fixed when
// the app is built, while the proxy reads BACKEND_URL when the server runs.
const nextConfig: NextConfig = {
  // Do not announce the framework in every response (NFR-8). Full security headers are task T37.
  poweredByHeader: false,
  images: {
    // Seed data uses placeholder images; real catalogue images will come from the CDN (T35).
    remotePatterns: [{ protocol: "https", hostname: "placehold.co" }],
  },
};

export default withNextIntl(nextConfig);
