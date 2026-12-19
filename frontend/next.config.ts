import type { NextConfig } from "next";
import createNextIntlPlugin from "next-intl/plugin";

const withNextIntl = createNextIntlPlugin("./src/i18n/request.ts");

// Where the Spring Boot backend runs. Server-side only; never exposed to the browser.
const backendUrl = process.env.BACKEND_URL ?? "http://localhost:8080";

const nextConfig: NextConfig = {
  // Do not announce the framework in every response (NFR-8). Full security headers are task T37.
  poweredByHeader: false,
  async rewrites() {
    // The browser only ever talks to this app. Same origin means no CORS, and the session cookie
    // and CSRF protection added in T07 work without cross-site settings.
    return [
      {
        source: "/api/:path*",
        destination: `${backendUrl}/api/:path*`,
      },
    ];
  },
  images: {
    // Seed data uses placeholder images; real catalogue images will come from the CDN (T35).
    remotePatterns: [{ protocol: "https", hostname: "placehold.co" }],
  },
};

export default withNextIntl(nextConfig);
