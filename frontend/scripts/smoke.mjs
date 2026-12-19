// End-to-end smoke test against a real production build. Run after `npm run build`:
//
//   npm run smoke
//
// It starts the built app on a free port, points it at a stub backend that records what it receives,
// and checks the things unit tests cannot: the <html lang> attribute, redirects, localised 404 pages,
// escaping of search text, response headers, and the /api proxy (including that the backend address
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
  const server = http.createServer((req, res) => {
    const record = { method: req.method, url: req.url, headers: req.headers };
    seen.push(record);
    if (req.url.startsWith("/api/v1/products?q=kurta")) {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ totalItems: 4, items: [{ title: "कुर्ता" }] }));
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

    console.log("\nThe /api proxy (backend address given at start-up, not at build)");
    r = await page(base, `/api/v1/products?q=kurta&size=2`);
    check("a search is forwarded and the answer returned", r.response.status === 200 && JSON.parse(r.text).totalItems === 4);
    const search = seen.find((s) => s.url.startsWith("/api/v1/products"));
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

    r = await page(base, "/api/v1/session", { method: "DELETE", headers: { "x-csrf-token": "t" } });
    check("DELETE is forwarded and a 204 stays empty", r.response.status === 204 && r.text === "");
    r = await page(base, "/api/v1/broken");
    check("a backend error keeps its status and body", r.response.status === 400 && JSON.parse(r.text).code === "VALIDATION_FAILED");
    check("the backend is told which client asked (X-Forwarded-For)", Boolean(search?.headers["x-forwarded-for"]), JSON.stringify(search?.headers));
    check("the backend sees its own address as the Host, not the browser's", search?.headers.host === `127.0.0.1:${backendPort}`, search?.headers.host);
  } finally {
    stopProcessTree(app);
    stub.close();
  }

  console.log(failures.length === 0 ? "\nAll smoke checks passed.\n" : `\n${failures.length} smoke check(s) FAILED:\n  - ${failures.join("\n  - ")}\n`);
  process.exit(failures.length === 0 ? 0 : 1);
}

main().catch((error) => {
  console.error(`\nSmoke test could not run: ${error.message}\n`);
  process.exit(2);
});
