import createMiddleware from "next-intl/middleware";
import { routing } from "./i18n/routing";

// Redirects "/" to "/en" (or "/hi" when the browser prefers Hindi) and keeps the language in the URL.
export default createMiddleware(routing);

export const config = {
  // Skip the API proxy, Next internals and anything with a file extension.
  matcher: "/((?!api|_next|_vercel|.*\\..*).*)",
};
