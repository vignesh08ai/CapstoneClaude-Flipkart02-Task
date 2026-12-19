// Proves the document checks can fail. A check that never fails tells you nothing, so this copies the
// repository, deliberately damages the copy in many ways, and confirms the right check notices each time.
//
//   node docs/selftest.mjs
//
// The real repository is never modified; the copy lives in the system temp folder and is deleted afterwards.
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, "../..");
const SKIP = new Set(["node_modules", "target", ".next", ".git", "reports", "coverage", "out"]);

const copy = mkdtempSync(path.join(os.tmpdir(), "storefront-selftest-"));
cpSync(repo, copy, { recursive: true, filter: (src) => !SKIP.has(path.basename(src)) });

const run = (script, extra = []) => {
  const r = spawnSync(process.execPath, [path.join(here, script), "--root", copy, ...extra], { encoding: "utf8" });
  return { code: r.status, out: (r.stdout ?? "") + (r.stderr ?? "") };
};
const original = (rel) => readFileSync(path.join(repo, rel), "utf8");
const restore = (rel) => writeFileSync(path.join(copy, rel), original(rel));
const write = (rel, text) => writeFileSync(path.join(copy, rel), text);

/** A mutation edits one file in the copy and names the check that must then fail. */
const text = (file, edit, expect, name) => ({ name, file, expect, script: "verify-docs.mjs", apply: () => {
  const before = original(file);
  const after = edit(before);
  if (after === before) throw new Error(`selftest bug: the edit "${name}" changed nothing in ${file}`);
  write(file, after);
} });
const append = (file, line, expect, name) => text(file, (t) => t.replace(/\s*$/, "\n") + line + "\n", expect, name);

const mutations = [
  // --- structure ---
  text("README.md", (t) => t.replace("| `backend/` | Spring Boot 4 / Java 21 modular monolith (Maven) |", "| `backend/` | Spring Boot 4 / Java 21 modular monolith (Maven) | stray cell |"), /table row has as many cells/, "a table row with an extra cell"),
  append("README.md", "TODO: write this section.", /leftover placeholders/, "a TODO left in a document"),
  append("README.md", "```", /Code blocks are balanced/, "a code block that is never closed"),
  text("README.md", (t) => t.replace("# Storefront\n", "Some intro\n\n# Storefront\n"), /starts with exactly one title/, "a title that is not on the first line"),
  text("requirements.md", (t) => t.replace("## 5. Assumptions", "## 5. Notes"), /expected sections/, "a required section renamed"),
  // --- references ---
  append("impl-plan.md", "See task T99 for details.", /Every task mentioned/, "a reference to a task that does not exist"),
  append("design-review.md", "This follows decision D-99.", /Every decision mentioned/, "a reference to a decision that does not exist"),
  append("README.md", "This implements FR-9.9.", /Every requirement mentioned/, "a reference to a requirement that does not exist"),
  append("README.md", "See `src/lib/doesnotexist.ts` for the code.", /file named in/, "a file named in backticks that does not exist"),
  append("README.md", "More in [the guide](docs/nope.md).", /markdown link/, "a link to a missing file"),
  append("README.md", "See [the plan](impl-plan.md#no-such-section).", /markdown link/, "a link to a missing section"),
  // --- consistency ---
  text("impl-plan.md", (t) => t.replace(/(\| T09 \| Catalogue schema[^\n]*\| L \| )T03( \|)/, "$1T03, T40$2"), /dependency order/, "a task that depends on a task listed after it"),
  text("impl-plan.md", (t) => t.replace(/(\| T03 \| Database migration framework[^\n]*\| S \| )T01( \|)/, "$1T09$2"), /circular/, "a dependency cycle (T03 and T09 need each other)"),
  text("impl-plan.md", (t) => t.replace("T01 → T03 → T09", "T01 → T25 → T09"), /critical path/, "a critical path step that is not a dependency"),
  text("impl-plan.md", (t) => t.replace("| T08, T16, T18 | Removed |", "| T08, T16, T18, T23 | Removed |"), /Progress table agrees/, "a task marked removed that the table still lists"),
  append("README.md", "Registered users keep their carts between visits.", /contradicts a later decision/, "text describing registered users (removed by D-17)"),
  append("README.md", "The backend address is fixed at build time.", /contradicts a later decision/, "text saying the backend address is fixed at build time"),
  append("architecture.md", "Redis stores the guest carts for every visitor.", /Redis is only described as optional/, "Redis described as holding the carts"),
  // Written without a fixed number, so adding a decision does not break the self-test.
  text("README.md", (t) => t.replace(/D-1 to D-\d+/, "D-1 to D-99"), /Quoted ranges/, "a wrong decision range in the README"),
  append("requirements.md", "- **FR-6.1** A brand-new requirement that nobody planned.", /Every requirement is planned/, "a requirement no task implements"),
  text("architecture.md", (t) => t.replaceAll("NFR-8d", "security assurance"), /Every requirement is designed/, "a requirement the architecture never mentions"),
  // --- facts ---
  text("requirements.md", (t) => t.replace("| Fashion | 15 days |", "| Fashion | 14 days |"), /Return windows/, "a return window that differs from the database"),
  text("README.md", (t) => t.replace("504 products, 2,490 variants", "500 products, 2,490 variants"), /Seed data size/, "wrong seed data counts"),
  text("README.md", (t) => t.replace("below 95%", "below 90%"), /Coverage limits/, "a coverage limit that differs from the build"),
  text("README.md", (t) => t.replace("per minute, default 20)", "per minute, default 50)"), /rate limit/, "a rate limit that differs from the configuration"),
  append("README.md", "Set `STOREFRONT_FOO` to switch foo on.", /Environment variables/, "an environment variable the application does not read"),
  append("README.md", "Use `GET /api/v1/wishlist` to list saved items.", /Every endpoint in README/, "an endpoint no controller serves"),
  text("README.md", (t) => t.replaceAll("POST /api/v1/orders", "SEND /api/v1/orders"), /Every endpoint in README/, "the order placement endpoint the README forgot to document"),
  append("README.md", "Use `DELETE /api/v1/orders/SF-AAAA-AAAA-AAAA` to cancel.", /Every endpoint in README/, "an order endpoint no controller serves"),
  text("README.md", (t) => t.replace(/^\| `DELETE \/api\/v1\/cart` \|.*\n/m, ""), /Every endpoint in README/, "a cart endpoint the README forgot to document"),
  text("README.md", (t) => t.replace(/^\| `POST \/api\/v1\/cart\/coupon` \|.*\n/m, ""), /Every endpoint in README/, "the coupon endpoint the README forgot to document"),
  append("README.md", "Use `POST /api/v1/cart/checkout` to buy.", /Every endpoint in README/, "a cart endpoint no controller serves"),
  append("README.md", "Run `npm run nonexistent` to start it.", /npm command/, "an npm script that does not exist"),
  text("README.md", (t) => t.replaceAll("__Host-sid", "__Host-session"), /Cookie and header names/, "a wrong cookie name"),
  text("README.md", (t) => t.replace("optional `fieldErrors`", "optional `field`"), /error body/, "an error body field that does not exist"),
  text("frontend/src/lib/catalogue.ts", (t) => t.replace(".slice(0, 100)", ".slice(0, 250)"), /Limits and languages/, "a frontend keyword limit that differs from the backend's"),
  text("architecture.md", (t) => t.replace("30-day expiry", "14-day expiry").replaceAll("30 days", "14 days"), /Session lifetime/, "a session lifetime that differs from the configuration"),
];

const encoding = [
  { name: "garbled text (UTF-8 read as a Windows code page)", apply: () => write("README.md", original("README.md") + "\nArrow: \u00E2\u2020\u2019 and \u00E0\u00A4\u00B9\n") , expect: /garbled text/ },
  { name: "bytes that are not valid UTF-8", apply: () => writeFileSync(path.join(copy, "backend/docs/broken.md"), Buffer.from([0x23, 0x20, 0x68, 0xff, 0xfe, 0x0a])), expect: /not valid UTF-8/ },
  { name: "a byte-order mark at the start of a source file", apply: () => writeFileSync(path.join(copy, "frontend/src/lib/money.ts"), Buffer.concat([Buffer.from([0xef, 0xbb, 0xbf]), readFileSync(path.join(repo, "frontend/src/lib/money.ts"))])), expect: /byte-order mark/ },
  { name: "a lost character (U+FFFD)", apply: () => write("README.md", original("README.md") + "\nPrice: \uFFFD1,299\n"), expect: /replacement character/ },
];

let failures = 0;
const row = (ok, name, detail = "") => { console.log(`${ok ? "  ok  " : " FAIL "} ${name}${detail ? `\n         ${detail}` : ""}`); if (!ok) failures++; };

console.log(`Self-test of the document checks (working copy: ${copy})\n`);
try {
  const base = run("verify-docs.mjs", ["--quiet"]);
  row(base.code === 0, "Baseline: the unmodified copy passes every document check", base.code === 0 ? "" : base.out.split("\n").slice(0, 8).join("\n         "));
  const baseEnc = run("check-encoding.mjs");
  row(baseEnc.code === 0, "Baseline: the unmodified copy has no encoding problems", baseEnc.code === 0 ? "" : baseEnc.out.slice(0, 300));
  if (base.code !== 0 || baseEnc.code !== 0) throw new Error("The baseline is not clean, so mutation results would be meaningless.");

  console.log("\nDocument damage that must be noticed");
  for (const m of mutations) {
    try {
      m.apply();
      const r = run(m.script, ["--quiet"]);
      const failedLines = r.out.split("\n").filter((l) => /^\s*FAIL\b/.test(l));
      const caught = r.code === 1 && failedLines.some((l) => m.expect.test(l));
      row(caught, m.name, caught ? "" : r.code === 0 ? "NOT DETECTED: every check still passed" : `failed, but not in the expected check (${m.expect}). Failed: ${failedLines.join(" | ").slice(0, 200)}`);
    } finally {
      restore(m.file);
    }
  }

  console.log("\nText damage that must be noticed");
  for (const m of encoding) {
    try {
      m.apply();
      const r = run("check-encoding.mjs");
      const caught = r.code === 1 && m.expect.test(r.out);
      row(caught, m.name, caught ? "" : "NOT DETECTED");
    } finally {
      for (const f of ["README.md", "frontend/src/lib/money.ts"]) restore(f);
      const broken = path.join(copy, "backend/docs/broken.md");
      if (existsSync(broken)) rmSync(broken);
    }
  }
  const after = run("verify-docs.mjs", ["--quiet"]);
  row(after.code === 0, "After all the damage was undone, the copy passes again (the test left nothing behind)");
} finally {
  rmSync(copy, { recursive: true, force: true });
}

const total = mutations.length + encoding.length + 3;
console.log(failures === 0 ? `\nSelf-test passed: all ${total} situations behaved as expected.\n` : `\nSelf-test FAILED: ${failures} of ${total} situations did not behave as expected.\n`);
process.exit(failures === 0 ? 0 : 1);
