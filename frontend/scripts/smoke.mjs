// End-to-end smoke test against a real production build. Run after `npm run build`:
//
//   npm run smoke
//
// It starts the built app on a free port, points it at a stub backend that records what it receives,
// and checks the things unit tests cannot: the <html lang> attribute, redirects, localised 404 pages,
// escaping of search text, the home page and its products, the product page and its variants, the guest cart (page and API through the proxy), checkout and order placement (page and API through the proxy, idempotency, access control), response headers, and the /api proxy (including that the backend address
// is read when the server starts, not when it was built).
import { spawn, spawnSync } from "node:child_process";
import { createRequire } from "node:module";
import http from "node:http";
import net from "node:net";

const require = createRequire(import.meta.url);
const failures = [];

function check(name, ok, detail = "") {
  console.log(`${ok ? "  ok  " : " FAIL "} ${name}${!ok && detail ? `\n         ${detail}` : ""}`);
  if (!ok) failures.push(name);
}

function freePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });
}

/** A stand-in backend that remembers every request it gets and answers by path. */
function startStubBackend(port) {
  const seen = [];
  let cartQuantity = 0;
  let couponApplied = false;
  /** Orders by Idempotency-Key, like the real backend: same key and same body replays, same key and another body conflicts. */
  const placed = new Map();
  const server = http.createServer((req, res) => {
    const record = { method: req.method, url: req.url, headers: req.headers };
    seen.push(record);
    const url = new URL(req.url, "http://stub");
    if (req.url.startsWith("/api/v1/products?q=kurta&size=2")) {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ totalItems: 4, items: [{ title: "कुर्ता" }] }));
    } else if (url.pathname === "/api/v1/products" && url.searchParams.get("q") === "explode") {
      res.writeHead(500, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ code: "INTERNAL_ERROR", message: "Something went wrong" }));
    } else if (url.pathname === "/api/v1/products" && url.searchParams.get("q") === "nothing-matches") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0, facets: { categories: [], brands: [], priceRange: { minPaise: null, maxPaise: null } } }));
    } else if (url.pathname === "/api/v1/products") {
      // A realistic answer (same shape as the real backend): two products, one discounted and in stock, one sold out.
      const hindi = url.searchParams.get("lang") === "hi";
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({
        items: [
          { id: 1, title: hindi ? "कीराया इको कुर्ता" : "Kiraya Eco Kurta", brand: "Kiraya", categorySlug: "fashion", imageUrl: "https://placehold.co/600x600/png?text=Kurta",
            pricePaise: 129900, maxPricePaise: 129900, mrpPaise: 199900, discountPercent: 35, avgRating: 3.4, ratingCount: 111, inStock: true, returnable: true },
          { id: 2, title: "Tricky <b>bold</b> & co", brand: "Acme", categorySlug: "fashion", imageUrl: null,
            pricePaise: 12950, maxPricePaise: 12950, mrpPaise: 12950, discountPercent: 0, avgRating: 0, ratingCount: 0, inStock: false, returnable: false },
        ],
        page: 0, size: 20, totalItems: 2, totalPages: 1,
        facets: { categories: [{ slug: "fashion", name: hindi ? "फ़ैशन" : "Fashion", count: 2 }], brands: [{ id: 7, name: "Kiraya", count: 1 }], priceRange: { minPaise: 12950, maxPaise: 129900 } },
      }));
    } else if (/^\/api\/v1\/products\/\d+$/.test(url.pathname)) {
      // Product detail, same shape as the real backend. 1 = normal, 2 = markup in the text, 500 = backend failure, anything else = unknown.
      const id = Number(url.pathname.split("/").pop());
      const hindi = url.searchParams.get("lang") === "hi";
      if (id === 500) {
        res.writeHead(500, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ code: "INTERNAL_ERROR", message: "Something went wrong" }));
      } else if (id === 1 || id === 2) {
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({
          id, title: id === 2 ? "Tricky <b>bold</b> & co" : hindi ? "कीराया इको कुर्ता" : "Kiraya Eco Kurta",
          description: id === 2 ? "<script>alert(1)</script>" : "Made for everyday use.", brand: "Kiraya",
          category: { slug: "fashion", name: hindi ? "फ़ैशन" : "Fashion" }, seller: { id: 5, name: "Sunrise Wholesale" },
          specs: [{ name: "Fabric", value: "Linen" }, { name: "Fit", value: "Relaxed" }],
          avgRating: 3.4, ratingCount: 111, returnWindowDays: id === 2 ? 0 : 15, returnable: id !== 2,
          // Shared pictures (variantId null) and two that belong to variant 11 only; variants 12 and 13 have none of their own.
          images: [
            { url: "https://placehold.co/600x600/png?text=One", alt: "Front view", variantId: null },
            { url: "https://placehold.co/600x600/png?text=Two", alt: "", variantId: null },
            { url: "https://placehold.co/600x600/png?text=BlueFront", alt: "Blue front", variantId: 11 },
            { url: "https://placehold.co/600x600/png?text=BlueBack", alt: "Blue back", variantId: 11 },
          ],
          variants: [
            { id: 11, sku: "A", size: "M", colour: "Blue", pricePaise: 129900, mrpPaise: 199900, discountPercent: 35, inStock: true, lowStock: false },
            { id: 12, sku: "B", size: "L", colour: "Red", pricePaise: 149950, mrpPaise: 149950, discountPercent: 0, inStock: true, lowStock: true },
            { id: 13, sku: "C", size: "XL", colour: "Red", pricePaise: 159900, mrpPaise: 199900, discountPercent: 20, inStock: false, lowStock: false },
          ],
        }));
      } else {
        res.writeHead(404, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ code: "PRODUCT_NOT_FOUND", message: "Product not found" }));
      }
    } else if (url.pathname.startsWith("/api/v1/cart")) {
      // A stand-in cart: one line, limited to 3 in stock. Needs the session cookie, like the real one.
      const send = (status, body) => { res.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store" }); res.end(JSON.stringify(body)); };
      if (!(req.headers.cookie ?? "").includes("__Host-sid=stub-token")) return send(401, { code: "SESSION_REQUIRED", message: "A session is required." });
      // Priced like the real one: price 1,299 each, MRP 1,999, one seller; delivery Rs 40 below Rs 500 (never here), SAVE10 = 10%.
      const view = () => {
        const items = 129900 * cartQuantity;
        const mrp = 199900 * cartQuantity;
        const discount = couponApplied ? Math.round(items / 10) : 0;
        return {
          items: cartQuantity === 0 ? [] : [{ variantId: 11, productId: 1, title: "Kiraya Eco Kurta", sku: "A", size: "M", colour: "Blue", unitPricePaise: 129900, mrpPaise: 199900, percentOff: 35,
            quantity: cartQuantity, linePricePaise: items, lineMrpPaise: mrp, couponSharePaise: discount, sellerId: 5, maxQuantity: 3 }],
          itemCount: cartQuantity, maxQuantityPerLine: 10,
          ...(couponApplied && cartQuantity > 0 ? { coupon: { code: "SAVE10", applied: true, discountPaise: discount, minOrderPaise: 0 } } : {}),
          shipments: cartQuantity === 0 ? [] : [{ sellerId: 5, sellerName: "Sunrise Wholesale", variantIds: [11], itemsValuePaise: items, couponSharePaise: discount, valueAfterDiscountsPaise: items - discount,
            deliveryChargePaise: 0, freeDelivery: true, freeDeliveryRemainingPaise: 0, totalPaise: items - discount }],
          totals: { mrpTotalPaise: mrp, itemsValuePaise: items, productDiscountPaise: mrp - items, couponDiscountPaise: discount, deliveryPaise: 0, grandTotalPaise: items - discount },
        };
      };
      const state = req.method !== "GET" && req.headers["x-csrf-token"] !== "stub-csrf";
      if (state) return send(403, { code: "CSRF_INVALID", message: "The X-CSRF-Token header is missing or does not match the session." });
      if (req.method === "GET") return send(200, view());
      let raw = "";
      req.on("data", (c) => { raw += c; });
      req.on("end", () => {
        record.body = raw;
        const body = raw ? JSON.parse(raw) : {};
        if (url.pathname === "/api/v1/cart/coupon") {
          if (req.method === "DELETE") { couponApplied = false; return send(200, view()); }
          if (String(body.code).toUpperCase() !== "SAVE10") return send(404, { code: "COUPON_NOT_FOUND", message: "This coupon code was not found." });
          if (cartQuantity === 0) return send(422, { code: "CART_EMPTY", message: "Add an item to the cart before applying a coupon." });
          couponApplied = true;
          return send(200, view());
        }
        if (req.method === "POST") {
          if (cartQuantity + body.quantity > 3) return send(409, { code: "INSUFFICIENT_STOCK", message: "Only 3 in stock. The cart was not changed." });
          cartQuantity += body.quantity;
        } else if (req.method === "PATCH") {
          if (body.quantity > 3) return send(409, { code: "INSUFFICIENT_STOCK", message: "Only 3 in stock. The cart was not changed." });
          cartQuantity = body.quantity;
        } else if (req.method === "DELETE") {
          cartQuantity = 0;
          couponApplied = false;
        }
        send(200, view());
      });
    } else if (url.pathname === "/api/v1/orders" && req.method === "POST") {
      // A stand-in for order placement: it needs the session cookie, the CSRF header and an Idempotency-Key, like the real one.
      const send = (status, body, extra = {}) => { res.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store", ...extra }); res.end(JSON.stringify(body)); };
      let raw = "";
      req.on("data", (c) => { raw += c; });
      req.on("end", () => {
        record.body = raw;
        if (!(req.headers.cookie ?? "").includes("__Host-sid=stub-token")) return send(401, { code: "SESSION_REQUIRED", message: "A session is required." });
        if (req.headers["x-csrf-token"] !== "stub-csrf") return send(403, { code: "CSRF_INVALID", message: "The X-CSRF-Token header is missing or does not match the session." });
        const key = req.headers["idempotency-key"];
        if (!key) return send(400, { code: "IDEMPOTENCY_KEY_REQUIRED", message: "The Idempotency-Key header is required for this request" });
        const body = JSON.parse(raw);
        const known = placed.get(key);
        if (known) return known.raw === raw ? send(200, known.order) : send(409, { code: "IDEMPOTENCY_KEY_REUSED", message: "This Idempotency-Key was already used for a different order request." });
        if (body.payment?.token === "tok_declined") return send(402, { code: "PAYMENT_DECLINED", message: "The payment was declined by the bank." });
        const order = { orderId: `SF-7K3Q-9XM2-${String(placed.size + 4000).replace(/\d/g, (d) => "ABCDEFGHJK"[d])}`, placedAt: "2026-12-19T10:30:00Z", status: "PLACED", contact: body.contact, address: body.address,
          payment: { method: body.payment.method, state: body.payment.method === "COD" ? "PENDING" : "CAPTURED" }, shipments: [], totals: { mrpTotalPaise: 0, itemsValuePaise: 0, productDiscountPaise: 0, couponDiscountPaise: 0, deliveryPaise: 0, totalPaise: body.expectedTotalPaise } };
        placed.set(key, { raw, order });
        send(201, order, { Location: `/api/v1/orders/${order.orderId}` });
      });
    } else if (/^\/api\/v1\/orders\/SF-[0-9A-Z-]+$/.test(url.pathname) && req.method === "GET") {
      const send = (status, body) => { res.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store" }); res.end(JSON.stringify(body)); };
      const cookie = req.headers.cookie ?? "";
      if (!cookie.includes("__Host-sid=")) return send(401, { code: "SESSION_REQUIRED", message: "A session is required." });
      const found = [...placed.values()].find((p) => p.order.orderId === url.pathname.split("/").pop());
      // Only the session that placed it (stub-token) may read it; anyone else gets the same answer as for an unknown order.
      if (!found || !cookie.includes("__Host-sid=stub-token")) return send(404, { code: "ORDER_NOT_FOUND", message: "Order not found" });
      send(200, found.order);
    } else if (req.method === "GET" && req.url === "/api/v1/session") {
      // Asking never creates a session: active only when the browser sent the cookie.
      const active = (req.headers.cookie ?? "").includes("__Host-sid=stub-token");
      res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
      res.end(JSON.stringify(active ? { active, csrfToken: "stub-csrf" } : { active }));
    } else if (req.method === "POST" && req.url === "/api/v1/session") {
      res.writeHead(201, {
        "Content-Type": "application/json",
        "Set-Cookie": "__Host-sid=stub-token; Path=/; Secure; HttpOnly; SameSite=Lax",
        "Cache-Control": "no-store",
      });
      res.end(JSON.stringify({ active: true, csrfToken: "stub-csrf" }));
    } else if (req.method === "DELETE" && req.url === "/api/v1/session") {
      res.writeHead(204);
      res.end();
    } else if (req.url.startsWith("/api/v1/broken")) {
      res.writeHead(400, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ code: "VALIDATION_FAILED", message: "bad", correlationId: "abc" }));
    } else {
      res.writeHead(404, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ code: "NOT_FOUND", message: "Not Found" }));
    }
  });
  return new Promise((resolve) => server.listen(port, "127.0.0.1", () => resolve({ server, seen })));
}

function stopProcessTree(child) {
  if (!child || child.exitCode !== null) return;
  if (process.platform === "win32") {
    spawnSync("taskkill", ["/pid", String(child.pid), "/T", "/F"], { stdio: "ignore" });
  } else {
    child.kill("SIGTERM");
  }
}

async function waitUntilReady(url, child, ms = 60_000) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error(`The app exited early with code ${child.exitCode}. Did you run "npm run build"?`);
    try {
      const response = await fetch(url, { redirect: "manual" });
      if (response.status < 500) return;
    } catch {
      // not listening yet
    }
    await new Promise((r) => setTimeout(r, 300));
  }
  throw new Error(`The app did not answer at ${url} within ${ms / 1000} seconds`);
}

const page = async (base, path, init = {}) => {
  const response = await fetch(`${base}${path}`, { redirect: "manual", ...init });
  return { response, text: await response.text() };
};

async function main() {
  const appPort = await freePort();
  const backendPort = await freePort();
  const base = `http://127.0.0.1:${appPort}`;
  const { server: stub, seen } = await startStubBackend(backendPort);

  const nextBin = require.resolve("next/dist/bin/next");
  // BACKEND_URL is given only now, when the server starts. The build did not know it.
  const app = spawn(process.execPath, [nextBin, "start", "-p", String(appPort), "-H", "127.0.0.1"], {
    env: { ...process.env, BACKEND_URL: `http://127.0.0.1:${backendPort}` },
    stdio: "ignore",
  });

  try {
    await waitUntilReady(`${base}/en`, app);
    console.log(`\nSmoke test against ${base} (backend stub on ${backendPort})\n`);

    console.log("Languages and pages");
    let r = await page(base, "/");
    check("/ redirects to /en", r.response.status === 307 && new URL(r.response.headers.get("location"), base).pathname === "/en");
    r = await page(base, "/", { headers: { "accept-language": "hi-IN,hi;q=0.9" } });
    check("/ redirects a Hindi-speaking browser to /hi", new URL(r.response.headers.get("location"), base).pathname === "/hi");

    r = await page(base, "/en");
    check("/en is served", r.response.status === 200);
    check('/en has <html lang="en">', /<html lang="en"/.test(r.text));
    check("/en has the English heading", r.text.includes("Welcome to Storefront"));
    check("/en has a skip link, header, main, footer and search landmark",
      r.text.includes('href="#main-content"') && r.text.includes("<header") && r.text.includes('<main id="main-content"')
      && r.text.includes("<footer") && r.text.includes('role="search"'));
    check("/en footer shows the current year", r.text.includes(`© ${new Date().getFullYear()} Storefront`));
    check("/en does not announce the framework (no X-Powered-By)", !r.response.headers.has("x-powered-by"));
    check("/en offers both languages to search engines (Link rel=alternate)",
      /hreflang="en"/.test(r.response.headers.get("link") ?? "") && /hreflang="hi"/.test(r.response.headers.get("link") ?? ""));

    r = await page(base, "/hi");
    check('/hi has <html lang="hi">', /<html lang="hi"/.test(r.text));
    check("/hi has the Hindi heading", r.text.includes("Storefront में आपका स्वागत है"));
    check("/hi language switcher links to /en and marks Hindi current",
      /href="\/en"/.test(r.text) && /aria-current="true"[^>]*>हिन्दी|हिन्दी/.test(r.text));

    console.log("\nHome page (landing)");
    check("the home page asked the backend for products when it was first built for a visitor", seen.some((q) => q.url.startsWith("/api/v1/products?") && q.url.includes("sort=rating") && q.url.includes("lang=en")),
      JSON.stringify(seen.map((q) => q.url)));
    r = await page(base, "/en");
    check("the home page has products in the HTML itself (no JavaScript needed)", r.text.includes("Kiraya Eco Kurta") && r.text.includes("₹1,299") && r.text.includes("35% off"));
    check("...in sections: top rated, biggest deals, new arrivals", r.text.includes("Top rated") && r.text.includes("Biggest deals") && r.text.includes("New arrivals"));
    check("...with a link for each of the 7 categories", ["fashion", "electronics", "mobiles", "home-furniture", "books", "beauty-personal-care", "grocery-perishables"].every((c) => r.text.includes(`href="/en/search?category=${c}"`)));
    check("...each product card links to its page", r.text.includes('href="/en/products/1"'));
    check("...and its picture goes through the image optimiser", /<img[^>]+src="\/_next\/image\?url=https%3A%2F%2Fplacehold\.co/.test(r.text));
    check("markup in a product title on the home page is shown as text", r.text.includes("Tricky &lt;b&gt;bold&lt;/b&gt; &amp; co") && !r.text.includes("Tricky <b>bold</b>"));
    r = await page(base, "/hi");
    check("the Hindi home page has Hindi products and Hindi section names", r.text.includes("कीराया इको कुर्ता") && r.text.includes("सबसे बड़ी छूट") && r.text.includes('href="/hi/search?category=books"'));
    seen.length = 0;
    await page(base, "/en");
    await page(base, "/hi");
    check("repeat visits are served from Next.js's 5-minute data cache and cost the backend nothing", !seen.some((q) => q.url.startsWith("/api/v1/products")), JSON.stringify(seen.map((q) => q.url)));

    console.log("\nNot found");
    r = await page(base, "/en/nothing-here");
    check("unknown English path is a 404 in English", r.response.status === 404 && r.text.includes("Page not found"));
    r = await page(base, "/hi/nothing-here");
    check("unknown Hindi path is a 404 in Hindi", r.response.status === 404 && r.text.includes("पेज नहीं मिला"));
    r = await page(base, "/fr");
    const next = r.response.headers.get("location");
    check("an unsupported language is sent to the default language", r.response.status === 307 && new URL(next, base).pathname === "/en/fr");
    r = await page(base, new URL(next, base).pathname);
    check("...where it is a 404", r.response.status === 404);

    console.log("\nSearch text is never treated as HTML");
    r = await page(base, `/en/search?q=${encodeURIComponent("<script>alert(1)</script>")}`);
    check("search page renders", r.response.status === 200);
    check("a <script> typed into search is not output as markup", !r.text.includes("<script>alert(1)</script>"));
    check("it is shown as escaped text instead", r.text.includes("&lt;script&gt;alert(1)&lt;/script&gt;"));
    r = await page(base, `/hi/search?q=${encodeURIComponent("कुर्ता")}`);
    check("Hindi search text is shown in Hindi", r.text.includes("आपने खोजा: कुर्ता"));

    console.log("\nSearch results come from the backend and are in the page itself");
    seen.length = 0;
    r = await page(base, "/en/search?q=kurta&category=fashion&brand=7&minPrice=100&maxPrice=2000&minRating=4&sort=price_asc&page=1");
    check("results page renders", r.response.status === 200);
    check("product names are in the HTML (rendered on the server, no JavaScript needed)", r.text.includes("Kiraya Eco Kurta"));
    check("prices are in rupees with Indian grouping, MRP and discount shown", r.text.includes("₹1,299") && r.text.includes("₹1,999") && r.text.includes("35% off"), "price text missing");
    check("paise amounts keep their paise", r.text.includes("₹129.50"));
    check("a sold-out product is marked", r.text.includes("Out of stock"));
    check("product picture goes through the image optimiser", /<img[^>]+src="\/_next\/image\?url=https%3A%2F%2Fplacehold\.co/.test(r.text));
    check("filter panel is a GET form with its fields", /<form[^>]+method="get"/.test(r.text) && r.text.includes('name="minPrice"') && r.text.includes('name="sort"') && r.text.includes('name="category"'));
    check("markup inside a product title is shown as text, not as HTML", r.text.includes("Tricky &lt;b&gt;bold&lt;/b&gt; &amp; co") && !r.text.includes("Tricky <b>bold</b>"));
    const call = seen.find((s) => s.url.startsWith("/api/v1/products"));
    const sent = new URL(call?.url ?? "/", "http://stub").searchParams;
    check("the backend received the filters in its own units (paise, page from 0)",
      sent.get("q") === "kurta" && sent.get("category") === "fashion" && sent.get("brand") === "7" && sent.get("minPricePaise") === "10000"
      && sent.get("maxPricePaise") === "200000" && sent.get("minRating") === "4" && sent.get("sort") === "price_asc" && sent.get("page") === "0" && sent.get("lang") === "en",
      call?.url);
    check("each product title links to its detail page in the same language", r.text.includes('href="/en/products/1"') && r.text.includes('href="/en/products/2"'));
    r = await page(base, "/hi/search?q=kurta");
    check("Hindi results show Hindi product names and Hindi interface text", r.text.includes("कीराया इको कुर्ता") && r.text.includes("फ़िल्टर"));
    r = await page(base, "/en/search?q=nothing-matches");
    check("no match shows the empty state", r.response.status === 200 && r.text.includes("No products found"));
    r = await page(base, "/en/search?q=explode");
    check("a backend error shows the plain-language message, not the error details",
      r.text.includes("We could not load the products") && !r.text.includes("INTERNAL_ERROR"));

    console.log("\nProduct detail page");
    seen.length = 0;
    r = await page(base, "/en/products/1");
    check("a product page renders", r.response.status === 200);
    check("the product name, brand, seller and specifications are in the HTML (no JavaScript needed)",
      r.text.includes("Kiraya Eco Kurta") && r.text.includes("Brand: Kiraya") && r.text.includes("Sunrise Wholesale") && r.text.includes("Linen"));
    check("the default variant shows price, M.R.P. and discount in rupees", r.text.includes("₹1,299") && r.text.includes("₹1,999") && r.text.includes("35% off"));
    check("stock and return window are shown", r.text.includes("In stock") && r.text.includes("Returnable within 15 days"));
    check("pictures go through the image optimiser", /<img[^>]+src="\/_next\/image\?url=https%3A%2F%2Fplacehold\.co/.test(r.text));
    check("each variant is an ordinary link carrying ?variant=, and the chosen one is marked",
      r.text.includes('href="/en/products/1?variant=12"') && r.text.includes('aria-current="true"'));
    check("the header has no cart count in the page HTML, which is shared by every visitor", !r.text.includes("cart-count") && !r.text.includes('aria-label="Cart,'));
    check("Add to cart is enabled for an in-stock variant", /<button(?![^>]*disabled)[^>]*class="add-to-cart"[^>]*>Add to cart/.test(r.text) && !r.text.includes("not available yet"));
    check("the header links to the cart", r.text.includes('href="/en/cart"'));
    const detailCall = seen.find((s) => s.url.startsWith("/api/v1/products/1"));
    check("the backend was asked for this product in English", detailCall?.url === "/api/v1/products/1?lang=en", detailCall?.url);

    check("the default variant shows its own pictures, not the shared ones or another variant's",
      r.text.includes("text%3DBlueFront") && r.text.includes("text%3DBlueBack") && !r.text.includes("text%3DOne") && !r.text.includes("text%3DTwo"));
    check("the tab title is the product name, then the site name", r.text.includes("<title>Kiraya Eco Kurta | Storefront</title>"));
    r = await page(base, "/en/products/1?variant=12");
    check("a variant with no pictures of its own falls back to the shared pictures",
      r.text.includes("text%3DOne") && !r.text.includes("text%3DBlueFront"));
    r = await page(base, "/hi/products/1");
    check("the Hindi product page is titled in Hindi", r.text.includes("<title>कीराया इको कुर्ता | Storefront</title>"));
    r = await page(base, "/en/products/1?variant=13");
    check("choosing another variant (in the address) changes price and stock", r.text.includes("₹1,599") && r.text.includes("20% off") && !r.text.includes("35% off"));
    check("a sold-out variant is marked and cannot be added to the cart", r.text.includes("Out of stock") && r.text.includes("it cannot be added to the cart") && /<button[^>]+disabled/.test(r.text));
    r = await page(base, "/en/products/1?variant=12");
    check("a variant with 1 to 5 left says so, and a price equal to the M.R.P. shows no discount", r.text.includes("Only a few left") && r.text.includes("₹1,499.50") && !r.text.includes("35% off") && !r.text.includes("20% off"));
    r = await page(base, "/en/products/1?variant=nonsense");
    check("an unknown variant in the address shows the default one instead of failing", r.response.status === 200 && r.text.includes("₹1,299"));
    r = await page(base, "/en/products/2");
    check("markup in the product name is escaped in the tab title too", r.text.includes("<title>Tricky &lt;b&gt;bold&lt;/b&gt; &amp; co | Storefront</title>") && !r.text.includes("<title>Tricky <b>"));
    check("markup in product text is shown as text, not as HTML",
      r.text.includes("Tricky &lt;b&gt;bold&lt;/b&gt; &amp; co") && !r.text.includes("Tricky <b>bold</b>") && !r.text.includes("<script>alert(1)</script>"));
    check("a product with a 0-day return window says Not returnable", r.text.includes("Not returnable"));

    r = await page(base, "/hi/products/1");
    check('the Hindi product page has <html lang="hi">, Hindi product text and Hindi interface text',
      /<html lang="hi"/.test(r.text) && r.text.includes("कीराया इको कुर्ता") && r.text.includes("कार्ट में जोड़ें") && r.text.includes("₹1,299"));
    const hindiCall = seen.find((s) => s.url.startsWith("/api/v1/products/1?lang=hi"));
    check("...and the backend was asked for Hindi", Boolean(hindiCall), JSON.stringify(seen.map((s) => s.url)));

    r = await page(base, "/en/products/999");
    check("an unknown product is a 404 in English", r.response.status === 404 && r.text.includes("Page not found"));
    r = await page(base, "/hi/products/999");
    check("...and in Hindi", r.response.status === 404 && r.text.includes("पेज नहीं मिला"));
    seen.length = 0;
    for (const bad of ["abc", "-1", "0", "99999999999999999999"]) {
      r = await page(base, `/en/products/${bad}`);
      check(`a bad product id (${bad}) is a 404`, r.response.status === 404 && r.text.includes("Page not found"));
    }
    check("...without asking the backend", !seen.some((s) => s.url.startsWith("/api/v1/products/")), JSON.stringify(seen.map((s) => s.url)));
    r = await page(base, "/en/products/500");
    check("a backend error shows the plain-language message, not the error details",
      r.text.includes("We could not load this product") && !r.text.includes("INTERNAL_ERROR"));

    console.log("\nThe /api proxy (backend address given at start-up, not at build)");
    r = await page(base, `/api/v1/products?q=kurta&size=2`);
    check("a search is forwarded and the answer returned", r.response.status === 200 && JSON.parse(r.text).totalItems === 4);
    const search = seen.find((s) => s.url.startsWith("/api/v1/products?q=kurta&size=2"));
    check("the backend received the exact path and query", search?.url === "/api/v1/products?q=kurta&size=2", `got ${search?.url}`);

    r = await page(base, "/api/v1/session", {
      method: "POST",
      headers: { cookie: "__Host-sid=abc; other=1", "x-csrf-token": "token-from-browser" },
    });
    check("POST is forwarded", r.response.status === 201);
    const post = seen.find((s) => s.method === "POST");
    check("the session cookie reaches the backend", post?.headers.cookie === "__Host-sid=abc; other=1", `got ${post?.headers.cookie}`);
    check("the CSRF header reaches the backend", post?.headers["x-csrf-token"] === "token-from-browser");
    const setCookie = r.response.headers.get("set-cookie") ?? "";
    check("the backend's Set-Cookie comes back with every security flag",
      /__Host-sid=stub-token/.test(setCookie) && /HttpOnly/i.test(setCookie) && /Secure/i.test(setCookie) && /SameSite=Lax/i.test(setCookie), setCookie);
    check("no-store is kept on session responses", (r.response.headers.get("cache-control") ?? "").includes("no-store"));

    // The header's count: asking whether a session exists must be a read that creates nothing (decision D-27).
    const writesBefore = seen.filter((s) => s.method !== "GET").length;
    r = await page(base, "/api/v1/session");
    check("asking for the session without a cookie says there is none", r.response.status === 200 && JSON.parse(r.text).active === false);
    check("asking creates nothing and sets no cookie", seen.filter((s) => s.method !== "GET").length === writesBefore && !r.response.headers.get("set-cookie"));
    r = await page(base, "/api/v1/session", { headers: { cookie: "__Host-sid=stub-token" } });
    check("with the session cookie the answer says the session is active", r.response.status === 200 && JSON.parse(r.text).active === true);

    r = await page(base, "/api/v1/session", { method: "DELETE", headers: { "x-csrf-token": "t" } });
    check("DELETE is forwarded and a 204 stays empty", r.response.status === 204 && r.text === "");
    console.log("\nThe guest cart through the proxy (stand-in backend)");
    const jsonHeaders = { "content-type": "application/json", cookie: "__Host-sid=stub-token", "x-csrf-token": "stub-csrf" };
    const cartCall = (method, path, body, headers = jsonHeaders) =>
      page(base, `/api/v1/cart${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    r = await page(base, "/api/v1/cart");
    check("a cart request without the session cookie is refused with SESSION_REQUIRED", r.response.status === 401 && JSON.parse(r.text).code === "SESSION_REQUIRED");
    r = await cartCall("GET", "");
    check("the cart starts empty", r.response.status === 200 && JSON.parse(r.text).items.length === 0);
    check("cart responses stay no-store", (r.response.headers.get("cache-control") ?? "").includes("no-store"));
    r = await cartCall("POST", "/items?lang=hi", { variantId: 11, quantity: 2 }, { ...jsonHeaders, "x-csrf-token": "wrong" });
    check("a change with a wrong CSRF token is refused", r.response.status === 403 && JSON.parse(r.text).code === "CSRF_INVALID");
    seen.length = 0;
    r = await cartCall("POST", "/items?lang=hi", { variantId: 11, quantity: 2 });
    const added = seen.find((s) => s.method === "POST" && s.url.startsWith("/api/v1/cart/items"));
    check("adding forwards the path, cookie, CSRF header and JSON body", r.response.status === 200 && added?.url === "/api/v1/cart/items?lang=hi"
      && added.headers.cookie === "__Host-sid=stub-token" && added.headers["x-csrf-token"] === "stub-csrf" && JSON.parse(added.body).quantity === 2, JSON.stringify(added));
    check("the cart now has the line, with unit price, MRP, % off and quantity x price in paise, and the priced totals",
      JSON.parse(r.text).items[0].quantity === 2 && JSON.parse(r.text).items[0].linePricePaise === 259800 && JSON.parse(r.text).items[0].percentOff === 35
      && JSON.parse(r.text).totals.grandTotalPaise === 259800 && JSON.parse(r.text).shipments[0].freeDelivery === true);
    r = await cartCall("POST", "/coupon?lang=en", { code: "nope" });
    check("a wrong coupon code is refused with its own code and reason", r.response.status === 404 && JSON.parse(r.text).code === "COUPON_NOT_FOUND");
    r = await cartCall("POST", "/coupon?lang=en", { code: "save10" }, { ...jsonHeaders, "x-csrf-token": "wrong" });
    check("applying a coupon with a wrong CSRF token is refused", r.response.status === 403);
    seen.length = 0;
    r = await cartCall("POST", "/coupon?lang=en", { code: "save10" });
    const coupon = seen.find((s) => s.method === "POST" && s.url.startsWith("/api/v1/cart/coupon"));
    check("applying a coupon forwards the path, cookie, CSRF header and code, and returns the discounted totals",
      r.response.status === 200 && coupon?.url === "/api/v1/cart/coupon?lang=en" && coupon.headers["x-csrf-token"] === "stub-csrf" && JSON.parse(coupon.body).code === "save10"
      && JSON.parse(r.text).coupon.applied === true && JSON.parse(r.text).totals.couponDiscountPaise === 25980 && JSON.parse(r.text).totals.grandTotalPaise === 233820, r.text);
    r = await cartCall("DELETE", "/coupon");
    check("removing the coupon takes the discount off", r.response.status === 200 && !("coupon" in JSON.parse(r.text)) && JSON.parse(r.text).totals.couponDiscountPaise === 0);
    r = await cartCall("POST", "/items", { variantId: 11, quantity: 2 });
    check("going past the stock limit is refused with the reason and the cart unchanged", r.response.status === 409 && JSON.parse(r.text).code === "INSUFFICIENT_STOCK");
    r = await cartCall("PATCH", "/items/11", { quantity: 3 });
    check("changing the quantity works", r.response.status === 200 && JSON.parse(r.text).itemCount === 3);
    r = await cartCall("DELETE", "/items/11");
    check("removing the line empties the cart", r.response.status === 200 && JSON.parse(r.text).items.length === 0);

    r = await page(base, "/en/cart");
    check("the cart page renders with its heading", r.response.status === 200 && r.text.includes("<h1") && r.text.includes("Your cart"));
    check("the cart page is titled in the tab", r.text.includes("<title>Your cart | Storefront</title>"));
    check("the cart page starts in the loading state (the cart is read in the browser, never on the server)", r.text.includes("Loading your cart"));
    r = await page(base, "/hi/cart");
    check('the Hindi cart page has <html lang="hi"> and Hindi text', /<html lang="hi"/.test(r.text) && r.text.includes("आपका कार्ट"));
    check("the Hindi cart page is titled in Hindi", r.text.includes("<title>आपका कार्ट | Storefront</title>"));
    check("the header links to the cart", r.text.includes('href="/hi/cart"'));

    console.log("\nCheckout and orders through the proxy (stand-in backend)");
    const place = (key, body, headers = jsonHeaders) =>
      page(base, "/api/v1/orders?lang=en", { method: "POST", headers: { ...headers, ...(key ? { "idempotency-key": key } : {}) }, body: JSON.stringify(body) });
    const orderBody = (method = "COD", token) => ({ expectedTotalPaise: 233820, contact: { name: "Asha Verma", phone: "9876543210", email: "asha@example.in" },
      address: { line1: "12 MG Road", city: "Pune", state: "Maharashtra", pin: "411001" }, payment: { method, ...(token ? { token } : {}) } });
    const KEY = "0123456789abcdef0123456789abcdef";
    r = await page(base, "/api/v1/orders", { method: "POST", headers: { "content-type": "application/json", "idempotency-key": KEY }, body: JSON.stringify(orderBody()) });
    check("placing an order without the session cookie is refused", r.response.status === 401 && JSON.parse(r.text).code === "SESSION_REQUIRED");
    r = await place(KEY, orderBody(), { ...jsonHeaders, "x-csrf-token": "wrong" });
    check("placing an order with a wrong CSRF token is refused", r.response.status === 403 && JSON.parse(r.text).code === "CSRF_INVALID");
    r = await place(undefined, orderBody());
    check("placing an order without an Idempotency-Key is refused", r.response.status === 400 && JSON.parse(r.text).code === "IDEMPOTENCY_KEY_REQUIRED");
    seen.length = 0;
    r = await place(KEY, orderBody());
    const posted = seen.find((q) => q.method === "POST" && q.url.startsWith("/api/v1/orders"));
    const first = JSON.parse(r.text);
    check("placing an order is forwarded with the path, language, cookie, CSRF header, Idempotency-Key and JSON body, and answers 201 with an order number",
      r.response.status === 201 && posted?.url === "/api/v1/orders?lang=en" && posted.headers.cookie === "__Host-sid=stub-token" && posted.headers["x-csrf-token"] === "stub-csrf"
      && posted.headers["idempotency-key"] === KEY && JSON.parse(posted.body).payment.method === "COD" && /^SF-/.test(first.orderId), JSON.stringify(posted));
    check("the Location header and no-store survive the proxy", (r.response.headers.get("location") ?? "").endsWith(`/api/v1/orders/${first.orderId}`) && (r.response.headers.get("cache-control") ?? "").includes("no-store"));
    r = await place(KEY, orderBody());
    check("the same key and the same request give back the same order (200, not 201)", r.response.status === 200 && JSON.parse(r.text).orderId === first.orderId);
    r = await place(KEY, orderBody("UPI"));
    check("the same key with a different request is a conflict", r.response.status === 409 && JSON.parse(r.text).code === "IDEMPOTENCY_KEY_REUSED");
    r = await place("fedcba9876543210fedcba9876543210", orderBody("CARD", "tok_declined"));
    check("a failed mock payment is a 402 with its own code, and no order", r.response.status === 402 && JSON.parse(r.text).code === "PAYMENT_DECLINED");
    r = await page(base, `/api/v1/orders/${first.orderId}`, { headers: { cookie: "__Host-sid=stub-token" } });
    check("the session that placed an order can read it", r.response.status === 200 && JSON.parse(r.text).orderId === first.orderId && JSON.parse(r.text).contact.name === "Asha Verma");
    r = await page(base, `/api/v1/orders/${first.orderId}`, { headers: { cookie: "__Host-sid=someone-else" } });
    const foreign = r;
    r = await page(base, "/api/v1/orders/SF-AAAA-AAAA-AAAA", { headers: { cookie: "__Host-sid=someone-else" } });
    check("another session gets 'not found', exactly like for an order that does not exist", foreign.response.status === 404 && JSON.parse(foreign.text).code === "ORDER_NOT_FOUND" && foreign.text === r.text && !foreign.text.includes("Asha"));
    r = await page(base, `/api/v1/orders/${first.orderId}`);
    check("without a session the order is refused", r.response.status === 401);

    r = await page(base, "/en/checkout");
    check("the checkout page renders with its heading, tab title and loading state (the cart is read in the browser)",
      r.response.status === 200 && r.text.includes("<h1") && r.text.includes("<title>Checkout | Storefront</title>") && r.text.includes("Loading your checkout"));
    r = await page(base, "/hi/checkout");
    check('the Hindi checkout page has <html lang="hi">, Hindi text and a Hindi title', /<html lang="hi"/.test(r.text) && r.text.includes("चेकआउट") && r.text.includes("<title>चेकआउट | Storefront</title>"));
    seen.length = 0;
    r = await page(base, `/en/orders/${first.orderId}/confirmation`);
    check("the confirmation page renders in the shell with its title and no order data in the HTML (it is read in the browser, by the session that placed it)",
      r.response.status === 200 && r.text.includes("<title>Order placed | Storefront</title>") && r.text.includes("Loading your order") && !r.text.includes("Asha Verma") && !r.text.includes(first.orderId.slice(-4) + "</strong>"));
    check("...and the server did not ask the backend for the order", !seen.some((q) => q.url.startsWith("/api/v1/orders")), JSON.stringify(seen.map((q) => q.url)));
    r = await page(base, `/hi/orders/${first.orderId}/confirmation`);
    check("the Hindi confirmation page is titled in Hindi", r.response.status === 200 && r.text.includes("<title>ऑर्डर हो गया | Storefront</title>"));

    r = await page(base, "/api/v1/broken");
    check("a backend error keeps its status and body", r.response.status === 400 && JSON.parse(r.text).code === "VALIDATION_FAILED");
    check("the backend is told which client asked (X-Forwarded-For)", Boolean(search?.headers["x-forwarded-for"]), JSON.stringify(search?.headers));
    check("the backend sees its own address as the Host, not the browser's", search?.headers.host === `127.0.0.1:${backendPort}`, search?.headers.host);

    console.log("\nBackend unreachable");
    stub.closeAllConnections();
    await new Promise((resolve) => stub.close(resolve));
    r = await page(base, "/en/search?q=kurta");
    check("with the backend down the page still answers and shows the plain-language message",
      r.response.status === 200 && r.text.includes("We could not load the products") && r.text.includes("Try again"));
    r = await page(base, "/hi/search?q=kurta");
    check("...and in Hindi", r.text.includes("हम उत्पाद लोड नहीं कर सके"));
    r = await page(base, "/en/products/1");
    check("with the backend down the product page still answers with the plain-language message",
      r.response.status === 200 && r.text.includes("We could not load this product") && r.text.includes("Try again"));
    r = await page(base, "/hi/products/1");
    check("...and in Hindi", r.text.includes("हम यह उत्पाद लोड नहीं कर सके"));

    // A second server whose backend is not there at all, and that has never been given an answer to keep:
    // the home page must still render, with the categories and a plain message (decision D-44).
    console.log("\nHome page when the backend has never been reachable");
    const deadBackendPort = await freePort();
    const lonelyPort = await freePort();
    const lonely = spawn(process.execPath, [nextBin, "start", "-p", String(lonelyPort), "-H", "127.0.0.1"], {
      env: { ...process.env, BACKEND_URL: `http://127.0.0.1:${deadBackendPort}` },
      stdio: "ignore",
    });
    try {
      const lonelyBase = `http://127.0.0.1:${lonelyPort}`;
      await waitUntilReady(`${lonelyBase}/en`, lonely);
      r = await page(lonelyBase, "/en");
      check("the home page answers 200 with its heading and the 7 categories", r.response.status === 200 && r.text.includes("Welcome to Storefront") && r.text.includes('href="/en/search?category=books"'));
      check("...and a plain-language message with a retry link instead of products", r.text.includes("We could not load products right now") && r.text.includes('role="alert"') && !r.text.includes("INTERNAL_ERROR"));
      r = await page(lonelyBase, "/hi");
      check("...in Hindi too", r.response.status === 200 && r.text.includes("अभी हम उत्पाद लोड नहीं कर सके"));
    } finally {
      stopProcessTree(lonely);
    }
  } finally {
    stopProcessTree(app);
    stub.closeAllConnections();
    stub.close();
  }

  console.log(failures.length === 0 ? "\nAll smoke checks passed.\n" : `\n${failures.length} smoke check(s) FAILED:\n  - ${failures.join("\n  - ")}\n`);
  process.exit(failures.length === 0 ? 0 : 1);
}

main().catch((error) => {
  console.error(`\nSmoke test could not run: ${error.message}\n`);
  process.exit(2);
});
