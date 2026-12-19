import type { ReactNode } from "react";
import Footer from "./Footer";
import Header from "./Header";
import SkipLink from "./SkipLink";

/**
 * The frame around every page: skip link, header, one main landmark, footer.
 * `tabIndex={-1}` lets the skip link move focus into the main area.
 */
export default function SiteShell({ children }: { children: ReactNode }) {
  return (
    <>
      <SkipLink />
      <Header />
      <main id="main-content" tabIndex={-1} className="container main">
        {children}
      </main>
      <Footer />
    </>
  );
}
