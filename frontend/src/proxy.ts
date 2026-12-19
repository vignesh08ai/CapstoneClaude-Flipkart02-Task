import createMiddleware from "next-intl/middleware";
import { NextResponse, type NextRequest } from "next/server";
import { routing } from "./i18n/routing";

const withLanguage = createMiddleware(routing);

/**
 * Where the Spring Boot backend runs, read on every request, so one build works in every
 * environment and the address is set when the server starts (not when it is built).
 */
export function backendUrl(): string {
  return process.env.BACKEND_URL ?? "http://localhost:8080";
}

function isApiPath(pathname: string): boolean {
  return pathname === "/api" || pathname.startsWith("/api/");
}

/**
 * Two jobs:
 * 1. `/api/*` is forwarded to the backend. The browser only ever talks to this app, so there is no
 *    CORS, and the session cookie and CSRF protection work without cross-site settings.
 * 2. Every other page gets a language: "/" goes to "/en" (or "/hi" when the browser prefers Hindi).
 */
export default function proxy(request: NextRequest) {
  const { pathname, search } = request.nextUrl;
  if (isApiPath(pathname)) {
    return NextResponse.rewrite(new URL(`${pathname}${search}`, backendUrl()));
  }
  return withLanguage(request);
}

export const config = {
  // Everything except Next internals and files with an extension (images, icons, scripts).
  matcher: "/((?!_next|_vercel|.*\\..*).*)",
};
