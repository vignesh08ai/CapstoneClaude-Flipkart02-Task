// Content-quality checks for the project documents. It treats the documents like code:
//   1. STRUCTURE      headings, tables and fences are well formed, no leftover placeholders
//   2. REFERENCES     every task, decision, requirement, file and link a document mentions really exists
//   3. CONSISTENCY    the plan's dependency order is valid, nothing removed is still used, no stale statements
//   4. TRACEABILITY   every requirement is planned and designed
//   5. FACTS          numbers and claims in the documents agree with the code and configuration
//
// Run:  node docs/verify-docs.mjs          (exit code 1 if any check fails)
import { existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
// --root <dir> checks another copy of the repository (used by selftest.mjs to prove the checks can fail)
const rootArg = process.argv.indexOf("--root");
const root = rootArg > -1 ? path.resolve(process.argv[rootArg + 1]) : path.resolve(here, "../..");
const quiet = process.argv.includes("--quiet");
const reportsDir = rootArg > -1 ? path.join(root, "verify/reports") : path.resolve(here, "../reports");

const DOCS = ["README.md", "requirements.md", "architecture.md", "design-review.md", "impl-plan.md", "code-review.md"];
/** Documents describing the current state. The review documents deliberately describe history too. */
const CURRENT = ["README.md", "requirements.md", "architecture.md", "impl-plan.md"];

const read = (rel) => readFileSync(path.join(root, rel), "utf8");
const lines = (rel) => read(rel).split(/\r?\n/);
const results = [];

function check(group, name, problems, { warn = false, note = "" } = {}) {
  const status = problems.length === 0 ? "pass" : warn ? "warn" : "fail";
  results.push({ group, name, status, problems, note });
}
function skip(group, name, why) {
  results.push({ group, name, status: "skip", problems: [why], note: "" });
}

// ---------- repository index (for "does this file exist?") ----------
const IGNORED = new Set(["node_modules", "target", ".next", ".git", "reports", "coverage", "out"]);
const allFiles = [];
(function walk(dir) {
  for (const entry of readdirSync(dir)) {
    if (IGNORED.has(entry)) continue;
    const full = path.join(dir, entry);
    if (statSync(full).isDirectory()) walk(full);
    else allFiles.push(path.relative(root, full).replace(/\\/g, "/"));
  }
})(root);
const fileExists = (rel) => allFiles.some((f) => f === rel) || existsSync(path.join(root, rel));

// ---------- markdown helpers ----------
/** Yields { text, lineNo, inFence } for each line, so checks can skip code blocks. */
function* scan(rel) {
  let fence = false;
  const all = lines(rel);
  for (let i = 0; i < all.length; i++) {
    const text = all[i];
    const isFence = /^\s*```/.test(text);
    if (isFence) {
      fence = !fence;
      yield { text, lineNo: i + 1, inFence: true, isFenceLine: true };
      continue;
    }
    yield { text, lineNo: i + 1, inFence: fence, isFenceLine: false };
  }
}

/** Splits one markdown table row into cells, honouring `code spans` and escaped pipes. */
function cellsOf(row) {
  const cells = [];
  let cur = "";
  let code = false;
  const body = row.trim().replace(/^\|/, "").replace(/\|$/, "");
  for (let i = 0; i < body.length; i++) {
    const ch = body[i];
    if (ch === "`") code = !code;
    if (ch === "|" && !code && body[i - 1] !== "\\") {
      cells.push(cur.trim());
      cur = "";
    } else cur += ch;
  }
  cells.push(cur.trim());
  return cells;
}

/** All tables in a file: { startLine, header, rows:[{lineNo, cells}] }. */
function tables(rel) {
  const out = [];
  let current = null;
  for (const { text, lineNo, inFence } of scan(rel)) {
    const isRow = !inFence && /^\s*\|/.test(text);
    if (isRow) {
      if (!current) current = { startLine: lineNo, header: cellsOf(text), rows: [] };
      else if (/^\s*\|[\s:|-]+\|\s*$/.test(text)) current.separator = lineNo;
      else current.rows.push({ lineNo, cells: cellsOf(text) });
    } else if (current) {
      out.push(current);
      current = null;
    }
  }
  if (current) out.push(current);
  return out;
}

const idsIn = (text, re) => [...text.matchAll(re)].map((m) => m[0]);
const unique = (a) => [...new Set(a)];

// =====================================================================
// 1. STRUCTURE
// =====================================================================
{
  const g = "1. Structure";
  const problems = [];
  for (const f of DOCS) {
    const h1 = [...scan(f)].filter((l) => !l.inFence && /^# /.test(l.text));
    if (h1.length !== 1) problems.push(`${f}: expected exactly one top-level heading, found ${h1.length}`);
    else if (h1[0].lineNo !== 1) problems.push(`${f}: the title is on line ${h1[0].lineNo}, not line 1`);
  }
  check(g, "Every document starts with exactly one title", problems);
}
{
  const g = "1. Structure";
  const required = {
    "README.md": [/^## Documents/, /^## Layout/, /^## Backend/, /^## Frontend/, /^## Catalogue API/, /^## Guest session/, /^## Conventions/],
    "requirements.md": [/^## 1\. Scope/, /^## 2\. Functional/, /^## 3\. Non-Functional/, /^## 4\. Out of Scope/, /^## 5\. Assumptions/],
    "architecture.md": [/^## 1\. Recommendation/, /^## 2\. Technology/, /^## 4\. Key Components/, /^## 5\. Data Model/, /^## 6\. Key Data Flows/, /^## 8\. Non-Functional/, /^## 10\. Risks/],
    "design-review.md": [/^## 1\. Verdict/, /^## 2\. Findings/, /^## 3\. Agreed Design Decisions/, /^## 4\. Open Items/],
    "impl-plan.md": [/^## Progress/, /^## 1\. How to Read/, /^## 2\. Task List/, /^## 3\. Critical Path/, /^## 4\. Blocked Tasks/, /^## 5\. Risks/],
    "code-review.md": [/^## 1\. Findings/, /^## 2\. Checklist/, /^## 3\. Evidence/, /^## 4\. Test numbers/, /^## 5\. What this review does not cover/],
  };
  const problems = [];
  for (const [file, patterns] of Object.entries(required)) {
    const headings = [...scan(file)].filter((l) => !l.inFence && /^#{1,3} /.test(l.text)).map((l) => l.text);
    for (const p of patterns) if (!headings.some((h) => p.test(h))) problems.push(`${file}: missing section matching ${p}`);
  }
  check(g, "Every document has its expected sections", problems);
}
{
  const g = "1. Structure";
  const problems = [];
  for (const f of DOCS) {
    for (const t of tables(f)) {
      const width = t.header.length;
      if (t.separator === undefined) problems.push(`${f}:${t.startLine}: table has no separator line under its header`);
      for (const r of t.rows) {
        if (r.cells.length !== width) problems.push(`${f}:${r.lineNo}: row has ${r.cells.length} cells but the header has ${width}`);
      }
    }
  }
  check(g, "Every table row has as many cells as its header", problems);
}
{
  const g = "1. Structure";
  const problems = [];
  for (const f of DOCS) {
    const fences = [...scan(f)].filter((l) => l.isFenceLine);
    if (fences.length % 2 !== 0) problems.push(`${f}: a code block is opened but never closed`);
  }
  check(g, "Code blocks are balanced", problems);
}
{
  const g = "1. Structure";
  const problems = [];
  // "undefined" is deliberately not listed: it is an ordinary English word. Statements that something
  // is still undefined when it is not are caught by the stale-text check instead.
  const bad = /\b(TODO|TBD|FIXME|XXX|lorem ipsum)\b|\?\?\?|<insert|\[object Object\]|\bNaN\b/i;
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      if (bad.test(l.text)) problems.push(`${f}:${l.lineNo}: ${l.text.trim().slice(0, 90)}`);
    }
  }
  check(g, "No leftover placeholders or programming artefacts", problems);
}
{
  const g = "1. Structure";
  const problems = [];
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      if (/[ \t]+$/.test(l.text) && !/^\s*\|/.test(l.text)) problems.push(`${f}:${l.lineNo}: trailing spaces`);
    }
    if (read(f).includes("\u0000") || read(f).includes("\uFFFD")) problems.push(`${f}: contains a corrupted character (U+FFFD)`);
  }
  check(g, "No corrupted characters; no trailing spaces", problems, { warn: true });
}
{
  const g = "1. Structure";
  const problems = [];
  for (const f of DOCS) {
    const seen = new Map();
    for (const l of scan(f)) {
      if (l.inFence || /^\s*\|/.test(l.text) || l.text.trim().length < 80) continue;
      const key = l.text.trim();
      if (seen.has(key)) problems.push(`${f}:${l.lineNo}: repeats line ${seen.get(key)}`);
      else seen.set(key, l.lineNo);
    }
  }
  check(g, "No copy-pasted duplicate paragraphs", problems, { warn: true });
}
{
  const g = "1. Structure";
  const problems = [];
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence || /^\s*\|/.test(l.text) || /^\s*#/.test(l.text)) continue;
      const prose = l.text.replace(/`[^`]*`/g, "CODE").replace(/\*\*/g, "");
      for (const sentence of prose.split(/(?<=[.!?])\s+/)) {
        const words = sentence.trim().split(/\s+/).filter(Boolean).length;
        if (words > 60) problems.push(`${f}:${l.lineNo}: a ${words}-word sentence: "${sentence.trim().slice(0, 70)}..."`);
      }
    }
  }
  check(g, "No sentence longer than 60 words (readability)", problems, { warn: true });
}

// =====================================================================
// parse the plan, decisions and requirements once
// =====================================================================
const plan = (() => {
  const tasks = [];
  const removed = new Set();
  for (const t of tables("impl-plan.md")) {
    if (!/^ID$/i.test(t.header[0]) || !/Depends on/i.test(t.header.join("|"))) continue;
    for (const r of t.rows) {
      const raw = r.cells[0];
      const id = raw.replace(/~/g, "").trim();
      if (!/^T\d+[a-z]?$/.test(id)) continue;
      const isRemoved = raw.includes("~~");
      if (isRemoved) removed.add(id);
      tasks.push({
        id,
        removed: isRemoved,
        lineNo: r.lineNo,
        title: r.cells[1],
        priority: r.cells[2],
        deps: isRemoved ? [] : idsIn(r.cells[4] ?? "", /T\d+[a-z]?/g),
        reqs: r.cells[5] ?? "",
      });
    }
  }
  return { tasks, removed, ids: new Set(tasks.map((t) => t.id)), byId: new Map(tasks.map((t) => [t.id, t])) };
})();

const decisions = (() => {
  const ids = new Set();
  for (const t of tables("design-review.md")) {
    if (!/^ID$/i.test(t.header[0]) || !/Decision/i.test(t.header[1] ?? "")) continue;
    for (const r of t.rows) {
      const id = r.cells[0].replace(/~/g, "").trim();
      if (/^D-\d+$/.test(id)) ids.add(id);
    }
  }
  return ids;
})();

const requirements = (() => {
  const fr = new Set();
  const nfr = new Set();
  for (const l of scan("requirements.md")) {
    const m = l.text.match(/^- \*\*(FR-\d+\.\d+)\b/);
    if (m && !l.inFence) fr.add(m[1]);
    const n = l.text.match(/^\|\s*(NFR-\d+[a-d]?)\s*\|/);
    if (n && !l.inFence) nfr.add(n[1]);
  }
  return { fr, nfr };
})();

const blockers = new Set();
for (const t of tables("impl-plan.md")) for (const r of t.rows) {
  const m = r.cells[0].replace(/~/g, "").trim().match(/^B-\d+$/);
  if (m) blockers.add(m[0]);
}
const findings = new Set();
for (const t of tables("code-review.md")) for (const r of t.rows) {
  const m = r.cells[0].trim().match(/^F\d+$/);
  if (m) findings.add(m[0]);
}

// =====================================================================
// 2. REFERENCES
// =====================================================================
{
  const g = "2. References";
  const problems = [];
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const id of unique(idsIn(l.text, /\bT\d{2}[a-z]?\b/g))) {
        if (!plan.ids.has(id)) problems.push(`${f}:${l.lineNo}: task ${id} does not exist in impl-plan.md`);
      }
    }
  }
  check(g, "Every task mentioned (T01, T15a...) exists in the plan", problems);
}
{
  const g = "2. References";
  const problems = [];
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const id of unique(idsIn(l.text, /\bD-\d+\b/g))) {
        if (!decisions.has(id)) problems.push(`${f}:${l.lineNo}: decision ${id} is not recorded in design-review.md`);
      }
    }
  }
  check(g, "Every decision mentioned (D-1...) is recorded", problems);
}
{
  const g = "2. References";
  const problems = [];
  const knownFR = requirements.fr;
  const knownNFR = requirements.nfr;
  for (const f of DOCS.filter((d) => d !== "requirements.md")) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const id of unique(idsIn(l.text, /\bFR-\d+\.\d+\b/g))) {
        if (!knownFR.has(id)) problems.push(`${f}:${l.lineNo}: requirement ${id} does not exist in requirements.md`);
      }
      for (const id of unique(idsIn(l.text, /\bNFR-\d+[a-d]?\b/g))) {
        if (!knownNFR.has(id)) problems.push(`${f}:${l.lineNo}: requirement ${id} does not exist in requirements.md`);
      }
    }
  }
  check(g, "Every requirement mentioned (FR-x.y, NFR-n) exists", problems);
}
{
  const g = "2. References";
  const problems = [];
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const id of unique(idsIn(l.text, /\bB-\d+\b/g))) if (!blockers.has(id)) problems.push(`${f}:${l.lineNo}: blocker ${id} is not defined in impl-plan.md`);
    }
  }
  for (const l of scan("code-review.md")) {
    if (l.inFence) continue;
    for (const id of unique(idsIn(l.text, /\bF\d+\b/g))) if (!findings.has(id)) problems.push(`code-review.md:${l.lineNo}: finding ${id} is not in the findings table`);
  }
  check(g, "Every blocker (B-n) and review finding (Fn) mentioned is defined", problems);
}
{
  const g = "2. References";
  const problems = [];
  const EXT = /\.(md|ts|tsx|mts|mjs|java|json|ya?ml|sql|tsv|properties|xml|css|cmd)$/i;
  const aliasRoots = ["", "backend/", "frontend/", "frontend/src/", "backend/src/main/resources/", "backend/src/main/resources/seed/", "backend/src/main/java/com/storefront/", "backend/src/test/java/com/storefront/", ".github/workflows/", ".github/"];
  const resolves = (token) => {
    let t = token.replace(/^@\//, "frontend/src/").replace(/^\.\//, "");
    if (aliasRoots.some((r) => fileExists(r + t))) return true;
    const base = t.split("/").pop();
    if (!t.includes("/")) return allFiles.some((f) => f.split("/").pop() === base);
    return allFiles.some((f) => f.endsWith("/" + t) || f === t);
  };
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const m of l.text.matchAll(/`([^`\n]+)`/g)) {
        const token = m[1].trim();
        if (token.startsWith("/") || token.startsWith("http") || /[*{}$<>()=:\s]/.test(token) || token.includes("..")) continue;
        if (!EXT.test(token)) continue;
        if (/^(next|react|vitest|jest)\b/.test(token) && !token.includes("/")) continue;
        if (!resolves(token)) problems.push(`${f}:${l.lineNo}: file \`${token}\` does not exist`);
      }
    }
  }
  check(g, "Every file named in `backticks` exists in the repository", problems);
}
{
  const g = "2. References";
  const problems = [];
  const slug = (h) => h.toLowerCase().replace(/[`*]/g, "").replace(/[^\p{L}\p{N}\s-]/gu, "").trim().replace(/\s+/g, "-");
  const anchors = (f) => new Set([...scan(f)].filter((l) => !l.inFence && /^#{1,6} /.test(l.text)).map((l) => slug(l.text.replace(/^#+\s*/, ""))));
  for (const f of DOCS) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const m of l.text.matchAll(/\[[^\]]+\]\(([^)\s]+)\)/g)) {
        const target = m[1];
        if (/^(https?:|mailto:)/.test(target)) continue;
        const [file, hash] = target.split("#");
        const dest = file === "" ? f : path.posix.normalize(file);
        if (!fileExists(dest)) problems.push(`${f}:${l.lineNo}: link to missing file ${dest}`);
        else if (hash && dest.endsWith(".md") && !anchors(dest).has(hash)) problems.push(`${f}:${l.lineNo}: link to missing section #${hash} in ${dest}`);
      }
    }
  }
  check(g, "Every markdown link points at something that exists", problems);
}

// =====================================================================
// 3. CONSISTENCY
// =====================================================================
const ancestors = (id, seen = new Set()) => {
  for (const d of plan.byId.get(id)?.deps ?? []) if (!seen.has(d)) { seen.add(d); ancestors(d, seen); }
  return seen;
};
{
  const g = "3. Consistency";
  const problems = [];
  const position = new Map(plan.tasks.map((t, i) => [t.id, i]));
  for (const t of plan.tasks) {
    for (const d of t.deps) {
      if (!plan.ids.has(d)) problems.push(`${t.id}: depends on ${d}, which is not a task`);
      else if (plan.removed.has(d)) problems.push(`${t.id}: depends on ${d}, which was removed`);
      else if (position.get(d) >= position.get(t.id)) problems.push(`${t.id}: depends on ${d}, but ${d} is listed after it (the plan claims dependency order)`);
    }
  }
  check(g, "Plan is in dependency order: every dependency exists, is not removed and is listed earlier", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  for (const t of plan.tasks) if (!t.removed && ancestors(t.id).has(t.id)) problems.push(`${t.id} depends on itself through a cycle`);
  check(g, "No circular dependencies", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  const text = read("impl-plan.md");
  const m = text.match(/^(T\d+[a-z]?(?:\s*→\s*T\d+[a-z]?)+)\s*$/m);
  if (!m) problems.push("impl-plan.md: the critical path line (T01 → ... ) was not found");
  else {
    const chain = m[1].split("→").map((s) => s.trim());
    for (let i = 1; i < chain.length; i++) {
      if (!plan.ids.has(chain[i])) problems.push(`critical path names unknown task ${chain[i]}`);
      else if (!ancestors(chain[i]).has(chain[i - 1])) problems.push(`critical path step ${chain[i - 1]} → ${chain[i]}: ${chain[i]} does not depend on ${chain[i - 1]}`);
    }
  }
  check(g, "Each step of the stated critical path is a real dependency", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  // the "Blocked by another task" table: rows whose first cell lists tasks and second cell names blockers
  for (const t of tables("impl-plan.md")) {
    if (!/Task/i.test(t.header[0]) || !/Cannot start until/i.test(t.header[1] ?? "")) continue;
    for (const r of t.rows) {
      if (/\bto\b/.test(r.cells[0])) continue; // ranges like "T38 to T42" are described in words
      const tasks = idsIn(r.cells[0], /T\d+[a-z]?/g);
      const blockersHere = idsIn(r.cells[1], /T\d+[a-z]?/g);
      for (const task of tasks) {
        if (!plan.ids.has(task)) { problems.push(`${task}: named in the blocked table but is not a task`); continue; }
        for (const b of blockersHere) if (!ancestors(task).has(b) && !(plan.byId.get(task).deps.includes(b))) problems.push(`${task} is said to wait for ${b}, but the task table does not list that dependency`);
      }
    }
  }
  check(g, "The 'blocked by' table agrees with the dependency column", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  const progress = tables("impl-plan.md").find((t) => /^Task$/i.test(t.header[0]) && /^Status$/i.test(t.header[1] ?? ""));
  if (!progress) problems.push("impl-plan.md: the Progress table was not found");
  else {
    for (const r of progress.rows) {
      const ids = idsIn(r.cells[0], /T\d+[a-z]?/g);
      const status = r.cells[1];
      for (const id of ids) {
        if (!plan.ids.has(id)) problems.push(`Progress: ${id} is not a task`);
        if (/Removed/i.test(status) && !plan.removed.has(id)) problems.push(`Progress says ${id} is removed, but the task table does not strike it out`);
        if (/Done/i.test(status) && plan.removed.has(id)) problems.push(`Progress says ${id} is done, but it was removed`);
      }
    }
    for (const id of plan.removed) {
      const row = progress.rows.find((r) => r.cells[0].includes(id));
      if (!row || !/Removed/i.test(row.cells[1])) problems.push(`${id} is struck out in the task table but Progress does not say it was removed`);
    }
    // anything done must not depend on anything that is not done
    const done = new Set();
    for (const r of progress.rows) if (/^Done/i.test(r.cells[1])) idsIn(r.cells[0], /T\d+[a-z]?/g).forEach((i) => done.add(i));
    for (const id of done) for (const d of plan.byId.get(id)?.deps ?? []) if (!done.has(d)) problems.push(`${id} is marked Done but depends on ${d}, which is not marked Done`);
  }
  check(g, "Progress table agrees with the task table (done, removed, on hold)", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  const stale = [
    { re: /\bregistered (users?|carts?)\b/i, ok: /~~|Removed|removed|D-17|out of scope|Out of scope|no registration|not registered|guest/i, why: "describes registered users, but the product is guest-only (D-17)" },
    { re: /\boptional registration\b/i, ok: /~~|Removed|removed|D-17/, why: "mentions optional registration (removed by D-17)" },
    { re: /\b(login|log in|log-in)\b/i, ok: /~~|Removed|removed|D-17|no login|No login|without login|no registration|No registration|Registration, login|guest|accounts/i, why: "mentions login, but there are no accounts (D-17)" },
    { re: /\bT(08|16|18)\b/, ok: /~~|Removed|removed|D-17/, why: "uses a task that was removed (T08, T16 or T18)" },
    { re: /guest carts?[^.|]*Redis|Redis[^.|]*guest carts?/i, ok: /~~|Superseded|superseded|D-17|not |no longer|instead of|never|Redis only|only a cache/i, why: "says guest carts live in Redis (changed to PostgreSQL by D-17)" },
    { re: /\b(rules?|windows?|period|periods)\s+(are\s+|is\s+)?(still\s+)?(undefined|unknown|to be (supplied|defined|decided))\b|\bundefined\s+(business\s+)?rules?\b/i, ok: /~~|Resolved|resolved|Still open|no longer/, why: "says a business rule is still undefined, but it has been decided (D-9, D-10, D-11)" },
    { re: /react-i18next/i, ok: /next-intl|D-16|instead of/i, why: "names react-i18next, but the app uses next-intl (D-16)" },
    { re: /full-text/i, ok: /D-15|not |instead|trigram|Full-text search with/i, why: "mentions full-text search, but search uses trigram matching (D-15)" },
    { re: /build-time|at build time|when (it|the app) is built/i, ok: /not |instead|no longer|rather than|fixed when|baked|would|was /i, why: "says the backend address is fixed at build time (it is runtime, D-19)" },
  ];
  for (const f of CURRENT) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      for (const s of stale) if (s.re.test(l.text) && !s.ok.test(l.text)) problems.push(`${f}:${l.lineNo}: ${s.why}: "${l.text.trim().slice(0, 100)}"`);
    }
  }
  check(g, "No statement contradicts a later decision (stale text)", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  const redis = /\bRedis\b/;
  const fine = /optional|later|not |cache|T12|D-17|D-18|superseded|Superseded|~~|no |Removed|never|only if|if added|ElastiCache Redis only|Redis is optional/i;
  for (const f of CURRENT) {
    for (const l of scan(f)) {
      if (l.inFence) continue;
      if (redis.test(l.text) && !fine.test(l.text)) problems.push(`${f}:${l.lineNo}: Redis presented as part of the current design: "${l.text.trim().slice(0, 100)}"`);
    }
  }
  check(g, "Redis is only described as optional/later, never as required", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  const maxD = Math.max(...[...decisions].map((d) => Number(d.slice(2))));
  const maxT = Math.max(...[...plan.ids].map((t) => Number(t.slice(1).replace(/\D/g, ""))));
  const readme = read("README.md");
  const mD = readme.match(/D-1 to D-(\d+)/);
  if (mD && Number(mD[1]) !== maxD) problems.push(`README says decisions go up to D-${mD[1]}, but the last recorded is D-${maxD}`);
  const mT = readme.match(/T01 to T(\d+)/);
  if (mT && Number(mT[1]) !== maxT) problems.push(`README says tasks go up to T${mT[1]}, but the last is T${maxT}`);
  const ids = [...decisions].map((d) => Number(d.slice(2))).sort((a, b) => a - b);
  for (let i = 1; i <= maxD; i++) if (!ids.includes(i)) problems.push(`decision D-${i} is missing (numbers should have no gaps)`);
  check(g, "Quoted ranges (D-1 to D-n, T01 to Tn) match the real last number; no gaps in decisions", problems);
}
{
  const g = "3. Consistency";
  const problems = [];
  const groups = new Map();
  for (const id of requirements.fr) {
    const [a, b] = id.replace("FR-", "").split(".").map(Number);
    if (!groups.has(a)) groups.set(a, []);
    groups.get(a).push(b);
  }
  for (const [a, list] of groups) {
    list.sort((x, y) => x - y);
    for (let i = 0; i < list.length; i++) if (list[i] !== i + 1) { problems.push(`FR-${a}.* has a gap: expected FR-${a}.${i + 1} but found FR-${a}.${list[i]}`); break; }
  }
  const nfrLines = [...scan("requirements.md")].filter((l) => /^\|\s*NFR-/.test(l.text) && !l.inFence).map((l) => l.text.split("|")[1].trim());
  const dupes = nfrLines.filter((x, i) => nfrLines.indexOf(x) !== i);
  for (const d of dupes) problems.push(`${d} appears twice in the requirements table`);
  if (requirements.fr.size < 20) problems.push(`only ${requirements.fr.size} functional requirements were found; the parser may be broken`);
  check(g, "Requirement numbers are contiguous and unique", problems);
}

// =====================================================================
// 4. TRACEABILITY
// =====================================================================
/** Expands text such as "FR-2.1 to 2.4", "FR-4.2, 4.3", "FR-1.x", "NFR-8 to 8d", "NFR-5, 6, 7" into requirement ids. */
function expandRequirements(text) {
  const out = new Set();
  const nfrOrder = [...requirements.nfr];
  const tokens = [...text.matchAll(/(N?FR)-(\d+(?:\.(?:\d+|x))?[a-d]?)|\bto\s+(\d+(?:\.\d+)?[a-d]?)|,\s*(\d+(?:\.\d+)?[a-d]?)(?![\d.]*\s*(?:to\b|[A-Za-z]{3}))/g)];
  let prefix = null;
  let group = null;
  let prev = null;
  let rangeFrom = null;
  const add = (id) => { if ((id.startsWith("FR") ? requirements.fr : requirements.nfr).has(id)) out.add(id); };
  const expandFR = (kind, first, last) => {
    // all FR ids in the same group between first and last inclusive
    const [g1, n1] = first.split(".").map(Number);
    const [, n2] = last.split(".").map(Number);
    for (let n = n1; n <= n2; n++) add(`FR-${g1}.${n}`);
  };
  for (const m of tokens) {
    if (m[1]) {
      prefix = m[1];
      const body = m[2];
      if (prefix === "FR") {
        const [g1, n] = body.split(".");
        group = g1;
        if (n === "x") requirements.fr.forEach((id) => { if (id.startsWith(`FR-${g1}.`)) out.add(id); });
        else add(`FR-${body}`);
        prev = `FR-${body}`;
      } else {
        add(`NFR-${body}`);
        prev = `NFR-${body}`;
      }
    } else if (m[3] && prev) {
      if (prefix === "FR") expandFR("FR", prev.replace("FR-", ""), m[3].includes(".") ? m[3] : `${group}.${m[3]}`);
      else {
        const a = nfrOrder.indexOf(prev);
        const b = nfrOrder.indexOf(`NFR-${m[3]}`);
        if (a >= 0 && b >= 0) for (let i = a; i <= b; i++) out.add(nfrOrder[i]);
      }
    } else if (m[4] && prefix) {
      if (prefix === "FR") { const id = m[4].includes(".") ? `FR-${m[4]}` : `FR-${group}.${m[4]}`; add(id); prev = id; }
      else { add(`NFR-${m[4]}`); prev = `NFR-${m[4]}`; }
    }
  }
  return out;
}
{
  const g = "4. Traceability";
  const covered = new Map();
  for (const t of plan.tasks) {
    if (t.removed) continue;
    for (const id of expandRequirements(t.reqs)) {
      if (!covered.has(id)) covered.set(id, []);
      covered.get(id).push(t.id);
    }
  }
  const missing = [...requirements.fr, ...requirements.nfr].filter((id) => !covered.has(id));
  check(g, "Every requirement is planned: at least one task lists it", missing.map((id) => `${id} is not listed by any task in impl-plan.md`), {
    note: `${requirements.fr.size} functional + ${requirements.nfr.size} non-functional requirements`,
  });
  // keep for the report
  results.traceability = [...requirements.fr, ...requirements.nfr].map((id) => ({ id, tasks: covered.get(id) ?? [] }));
}
{
  const g = "4. Traceability";
  const arch = expandRequirements(read("architecture.md"));
  const missing = [...requirements.fr, ...requirements.nfr].filter((id) => !arch.has(id));
  check(g, "Every requirement is designed: architecture.md addresses it", missing.map((id) => `${id} is not addressed anywhere in architecture.md`));
}
{
  const g = "4. Traceability";
  const problems = [];
  for (const t of plan.tasks) {
    if (t.removed) continue;
    if (!t.reqs || /^(none|n\/a)$/i.test(t.reqs.trim()) || t.reqs.trim() === "all") continue;
    if (expandRequirements(t.reqs).size === 0 && !/NFR|FR/.test(t.reqs)) problems.push(`${t.id}: lists "${t.reqs}", which is not a requirement`);
  }
  check(g, "Every task that cites a requirement cites a real one", problems);
}

// =====================================================================
// 5. FACTS: documents agree with code and configuration
// =====================================================================
const props = read("backend/src/main/resources/application.properties");
const pom = read("backend/pom.xml");
const vitestConfig = read("frontend/vitest.config.mts");
const pkg = JSON.parse(read("frontend/package.json"));

{
  const g = "5. Facts";
  const problems = [];
  const sql = read("backend/src/main/resources/db/migration/V2__catalogue.sql");
  const fromSql = new Map([...sql.matchAll(/\('([a-z0-9-]+)',\s*'([^']+)',\s*(\d+)\)/g)].map((m) => [m[2], Number(m[3])]));
  const section = read("requirements.md").split(/\*\*Return windows/)[1]?.split(/\n- \*\*/)[0] ?? "";
  const fromDoc = new Map([...section.matchAll(/^\s*\|\s*([^|]+?)\s*\|\s*(\d+)\s*(?:days?|\()/gm)].map((m) => [m[1], Number(m[2])]));
  if (fromSql.size !== 7) problems.push(`expected 7 categories in the migration, found ${fromSql.size}`);
  if (fromDoc.size !== 7) problems.push(`expected 7 return windows in requirements.md, found ${fromDoc.size}`);
  for (const [name, days] of fromSql) {
    if (!fromDoc.has(name)) problems.push(`category "${name}" is in the database but has no return window in requirements.md`);
    else if (fromDoc.get(name) !== days) problems.push(`${name}: requirements.md says ${fromDoc.get(name)} days, the database has ${days}`);
  }
  for (const name of fromDoc.keys()) if (!fromSql.has(name)) problems.push(`requirements.md lists category "${name}", which the database does not have`);
  check(g, "Return windows in requirements.md match the categories in the database migration", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const count = (f) => lines(f).filter((l) => l.trim()).length - 1;
  const actual = { products: count("backend/src/main/resources/seed/products.tsv"), variants: count("backend/src/main/resources/seed/variants.tsv"), translations: count("backend/src/main/resources/seed/translations.tsv") };
  const readme = read("README.md");
  const m = readme.match(/\((\d[\d,]*) products, ([\d,]+) variants, ([\d,]+) Hindi translations\)/);
  if (!m) problems.push("README.md: the seed data size sentence was not found");
  else {
    const doc = { products: Number(m[1].replace(/,/g, "")), variants: Number(m[2].replace(/,/g, "")), translations: Number(m[3].replace(/,/g, "")) };
    for (const k of Object.keys(actual)) if (doc[k] !== actual[k]) problems.push(`README says ${doc[k]} ${k}, the seed files have ${actual[k]}`);
  }
  const sellers = new Set(lines("backend/src/main/resources/seed/products.tsv").slice(1).filter(Boolean).map((l) => l.split("\t")[3]));
  const categories = new Set(lines("backend/src/main/resources/seed/products.tsv").slice(1).filter(Boolean).map((l) => l.split("\t")[1]));
  if (sellers.size < 5) problems.push(`requirements.md promises at least 5 sellers, the seed has ${sellers.size}`);
  if (categories.size !== 7) problems.push(`requirements.md promises 7 categories, the seed uses ${categories.size}`);
  check(g, "Seed data size quoted in README matches the seed files (and meets requirements.md)", problems, { note: `${actual.products} products, ${actual.variants} variants, ${actual.translations} translations, ${sellers.size} sellers` });
}
{
  const g = "5. Facts";
  const problems = [];
  const line = Number(pom.match(/<coverage\.min\.line>([\d.]+)</)[1]) * 100;
  const branch = Number(pom.match(/<coverage\.min\.branch>([\d.]+)</)[1]) * 100;
  const fl = Number(vitestConfig.match(/lines:\s*(\d+)/)[1]);
  const fb = Number(vitestConfig.match(/branches:\s*(\d+)/)[1]);
  const readme = read("README.md");
  const cr = read("code-review.md");
  if (!readme.includes(`below ${line}% and`) && !new RegExp(`below ${line}%`).test(readme)) problems.push(`README does not state the backend line gate of ${line}%`);
  if (!new RegExp(`${branch}%`).test(readme)) problems.push(`README does not state the backend branch gate of ${branch}%`);
  if (!new RegExp(`lines ${fl}%`).test(readme) || !new RegExp(`branches ${fb}%`).test(readme)) problems.push(`README does not state the frontend gates (lines ${fl}%, branches ${fb}%)`);
  if (!new RegExp(`${line}% lines / ${branch}% branches`).test(cr)) problems.push(`code-review.md does not state the backend gates ${line}% / ${branch}%`);
  if (!new RegExp(`${fl}% lines / ${fb}% branches`).test(cr)) problems.push(`code-review.md does not state the frontend gates ${fl}% / ${fb}%`);
  check(g, "Coverage limits quoted in the documents match pom.xml and vitest.config.mts", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const ttl = props.match(/storefront\.session\.ttl=(\d+)d/)?.[1];
  const touch = props.match(/storefront\.session\.touch-interval=(\d+)h/)?.[1];
  const rate = props.match(/session-create-per-minute=(\d+)/)?.[1];
  const rateDefault = read("backend/src/main/java/com/storefront/common/ratelimit/RateLimitProperties.java").match(/DefaultValue\("(\d+)"\)/)?.[1];
  const req = read("requirements.md");
  const arch = read("architecture.md");
  const readme = read("README.md");
  if (ttl !== "30") problems.push(`code uses a ${ttl}-day session, the documents say 30 days`);
  if (!/30 days/.test(req) || !/30 days/.test(arch) || !/30 days/.test(readme)) problems.push("30-day session lifetime is not stated in all of requirements, architecture and README");
  if (touch !== "1") problems.push(`code renews at most every ${touch} hour(s); documents say once an hour`);
  if (!/once an hour|once per hour|at most once a hour|an hour/i.test(arch)) problems.push("architecture.md does not state the hourly renewal");
  if (rate !== rateDefault) problems.push(`rate limit is ${rate} in application.properties but ${rateDefault} as the default in code`);
  if (!new RegExp(`default ${rate}\\b`).test(readme)) problems.push(`README does not state the default rate limit of ${rate}`);
  if (!new RegExp(`${rate} a minute`).test(arch)) problems.push(`architecture.md does not state the rate limit of ${rate} a minute`);
  check(g, "Session lifetime, renewal interval and rate limit match the configuration", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const reqSrc = read("backend/src/main/java/com/storefront/catalogue/ProductSearchRequest.java");
  const maxQ = reqSrc.match(/@Size\(max = (\d+)\) String q/)?.[1];
  const maxSize = reqSrc.match(/@Max\((\d+)\) Integer size/)?.[1];
  const defSize = reqSrc.match(/DEFAULT_PAGE_SIZE = (\d+)/)?.[1];
  const readme = read("README.md");
  if (!new RegExp(`\`size\` \\(1 to ${maxSize}\\)`).test(readme)) problems.push(`README says a different maximum page size than the code (${maxSize})`);
  if (maxQ !== "100") problems.push(`keyword limit in code is ${maxQ}, documents and the frontend use 100`);
  // The keyword is cut where the address is read (parseFilters), once, for every page that searches.
  const catalogue = read("frontend/src/lib/catalogue.ts");
  const form = read("frontend/src/components/SearchForm.tsx");
  if (!catalogue.includes(`.slice(0, ${maxQ})`)) problems.push(`frontend (src/lib/catalogue.ts) does not cut keywords to the backend limit of ${maxQ}`);
  if (!form.includes(`maxLength={${maxQ}}`)) problems.push("frontend search box does not use the backend keyword limit");
  if (defSize !== "20") problems.push(`default page size is ${defSize}`);
  const languages = read("backend/src/main/java/com/storefront/catalogue/Languages.java").match(/PATTERN = "([^"]+)"/)?.[1];
  const routing = read("frontend/src/i18n/routing.ts").match(/locales: \[([^\]]+)\]/)?.[1].replace(/["\s]/g, "").split(",").join("|");
  if (languages !== routing) problems.push(`backend languages (${languages}) differ from frontend languages (${routing})`);
  const searchLang = reqSrc.includes("Languages.PATTERN");
  if (!searchLang) problems.push("search does not use the shared language definition");
  check(g, "Limits and languages documented in README match the code on both sides", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const products = read("backend/src/main/java/com/storefront/catalogue/ProductController.java");
  const session = read("backend/src/main/java/com/storefront/session/SessionController.java");
  const cart = read("backend/src/main/java/com/storefront/cart/CartController.java");
  const orders = read("backend/src/main/java/com/storefront/order/OrderController.java");
  const expected = [
    ["GET /api/v1/products", products, /@RequestMapping\("\/api\/v1\/products"\)[\s\S]*@GetMapping\s*\n/],
    ["GET /api/v1/products/{id}", products, /@GetMapping\("\/\{id\}"\)/],
    ["GET /api/v1/session", session, /@RequestMapping\("\/api\/v1\/session"\)[\s\S]*@GetMapping\s*\n/],
    ["POST /api/v1/session", session, /@PostMapping\s*\n/],
    ["DELETE /api/v1/session", session, /@DeleteMapping\s*\n/],
    ["GET /api/v1/cart", cart, /@RequestMapping\("\/api\/v1\/cart"\)[\s\S]*@GetMapping\s*\n/],
    ["POST /api/v1/cart/items", cart, /@PostMapping\("\/items"\)/],
    ["PATCH /api/v1/cart/items/{variantId}", cart, /@PatchMapping\("\/items\/\{variantId\}"\)/],
    ["DELETE /api/v1/cart/items/{variantId}", cart, /@DeleteMapping\("\/items\/\{variantId\}"\)/],
    ["POST /api/v1/cart/coupon", cart, /@PostMapping\("\/coupon"\)/],
    ["DELETE /api/v1/cart/coupon", cart, /@DeleteMapping\("\/coupon"\)/],
    ["DELETE /api/v1/cart", cart, /@DeleteMapping\s*\n/],
    ["POST /api/v1/orders", orders, /@RequestMapping\("\/api\/v1\/orders"\)[\s\S]*@PostMapping\s*\n/],
    ["GET /api/v1/orders/{id}", orders, /@GetMapping\("\/\{orderId\}"\)/],
  ];
  const readme = read("README.md");
  for (const [route, src, re] of expected) {
    if (!re.test(src)) problems.push(`${route} is documented but not found in the controller`);
    const [method, p] = route.split(" ");
    // The whole address must match: `DELETE /api/v1/cart/items/{id}` does not document `DELETE /api/v1/cart`.
    const escaped = `${method} ${p}`.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    if (!new RegExp(`\`${escaped}(?=[\`?\\s])`).test(readme)) problems.push(`${route} exists in code but README does not document it`);
  }
  const claimed = unique([...readme.matchAll(/`(?:GET|POST|DELETE|PUT|PATCH) (\/api\/[^`?\s]+)/g)].map((m) => m[1]));
  // A documented address is served when it is a controller's base path, or its base path plus a mapping written on a method.
  const served = (c) => [products, session, cart, orders].some((src) => {
    const base = src.match(/@RequestMapping\("([^"]+)"\)/)?.[1];
    if (!base) return false;
    const rel = c.startsWith(base) ? c.slice(base.length) : undefined;
    if (rel === undefined) return false;
    const generic = rel.replace(/\/\d+/g, "/{id}");
    const mappings = [...src.matchAll(/@(?:Get|Post|Put|Patch|Delete)Mapping\("([^"]*)"\)/g)].map((m) => m[1].replace(/\{[a-zA-Z]+\}/g, "{id}"));
    return rel === "" || mappings.includes(rel.replace(/\{[a-zA-Z]+\}/g, "{id}")) || mappings.includes(generic);
  });
  for (const c of claimed) if (!served(c)) problems.push(`README documents ${c}, which no controller serves`);
  check(g, "Every endpoint in README exists in a controller, and every controller endpoint is documented", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const readme = read("README.md");
  const inProps = unique([...props.matchAll(/\$\{([A-Z][A-Z0-9_]+):/g)].map((m) => m[1]));
  const inReadme = unique([...readme.matchAll(/`((?:STOREFRONT|DB)_[A-Z0-9_]+)`/g)].map((m) => m[1]));
  for (const v of inProps) if (!inReadme.includes(v)) problems.push(`${v} is read by the application but README does not document it`);
  for (const v of inReadme) if (!inProps.includes(v)) problems.push(`README documents ${v}, which the application does not read`);
  check(g, "Environment variables in README match application.properties (both directions)", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const scripts = new Set(Object.keys(pkg.scripts));
  for (const f of CURRENT) {
    for (const l of scan(f)) {
      for (const m of l.text.matchAll(/npm run ([a-z:-]+)/g)) if (!scripts.has(m[1])) problems.push(`${f}:${l.lineNo}: \`npm run ${m[1]}\` is not a script in frontend/package.json`);
      if (/\bnpm test\b/.test(l.text) && !scripts.has("test")) problems.push(`${f}:${l.lineNo}: \`npm test\` has no script`);
    }
  }
  const ci = read(".github/workflows/ci.yml");
  for (const m of ci.matchAll(/npm run ([a-z:-]+)/g)) if (!scripts.has(m[1])) problems.push(`ci.yml runs \`npm run ${m[1]}\`, which is not a script`);
  check(g, "Every npm command in the documents and in CI is a real script", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const req = read("requirements.md");
  const arch = read("architecture.md");
  const plan_ = read("impl-plan.md");
  for (const need of ["₹40", "₹500"]) for (const [n, t] of [["requirements.md", req], ["architecture.md", arch], ["impl-plan.md", plan_]]) if (!t.includes(need)) problems.push(`${n} does not state ${need} (delivery rule)`);
  const dr = read("design-review.md");
  for (const [n, t] of [["requirements.md", req + arch], ["design-review.md", dr]]) if (!/RPO/.test(t) || !/5 min/.test(t)) problems.push(`${n} does not state the 5-minute recovery point`);
  if (!/1 hour/.test(arch) || !/1 hour/.test(dr)) problems.push("the 1-hour recovery time is not stated in both architecture.md and design-review.md");
  check(g, "Business rules (delivery charge, recovery targets) agree across documents", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const ci = read(".github/workflows/ci.yml");
  const needed = [["./mvnw -B verify", "backend build with the coverage gate"], ["npm audit", "dependency vulnerability check"], ["npm run lint", "lint"], ["npm run typecheck", "type check"], ["npm run test:coverage", "frontend tests with coverage gate"], ["npm run build", "build"], ["npm run smoke", "end-to-end smoke test"]];
  for (const [cmd, what] of needed) if (!ci.includes(cmd)) problems.push(`CI does not run ${what} (\`${cmd}\`)`);
  if (!fileExists(".github/dependabot.yml")) problems.push("dependabot.yml is missing");
  if (!/jacoco-maven-plugin/.test(pom)) problems.push("JaCoCo is not configured in pom.xml, yet the documents describe a coverage gate");
  if (!/thresholds:\s*\{[^}]*lines:\s*\d+/.test(vitestConfig)) problems.push("vitest coverage thresholds are not configured");
  check(g, "Quality gates described in the documents are really configured (CI, JaCoCo, vitest)", problems);
}
{
  const g = "5. Facts";
  const problems = [];
  const cookie = read("backend/src/main/java/com/storefront/session/SessionProperties.java");
  const security = [
    ["__Host-sid", cookie],
    ["X-CSRF-Token", read("backend/src/main/java/com/storefront/session/GuestSessionResolver.java")],
    ["Idempotency-Key", read("backend/src/main/java/com/storefront/common/idempotency/IdempotencyKey.java")],
    ["X-Correlation-Id", read("backend/src/main/java/com/storefront/common/api/CorrelationIdFilter.java")],
  ];
  const readme = read("README.md");
  for (const [name, src] of security) {
    if (!src.includes(name)) problems.push(`README names ${name}, which is not in the code`);
    if (!readme.includes(name)) problems.push(`${name} is in the code but README never mentions it`);
  }
  check(g, "Cookie and header names in README match the code", problems);
}

{
  const g = "5. Facts";
  const problems = [];
  const src = read("backend/src/main/java/com/storefront/common/api/ApiError.java");
  const fields = [...src.match(/record ApiError\(([\s\S]*?)\)\s*\{/)[1].matchAll(/\b(\w+),?\s*(?=\n|$)/g)].map((m) => m[1]).filter((n) => !["String", "Instant", "List"].includes(n));
  const documented = ["code", "message", "correlationId", "fieldErrors"];
  for (const f of documented) if (!fields.includes(f)) problems.push(`the documents name the error field "${f}", but ApiError has no such field (it has: ${fields.join(", ")})`);
  let described = 0;
  for (const f of CURRENT) {
    for (const l of scan(f)) {
      if (l.inFence || !/`code`/.test(l.text) || !/`message`/.test(l.text)) continue;
      described++;
      for (const d of documented) if (!l.text.includes(`\`${d}\``)) problems.push(`${f}:${l.lineNo}: describes the error body without "${d}": "${l.text.trim().slice(0, 100)}"`);
      if (/`field`/.test(l.text)) problems.push(`${f}:${l.lineNo}: says \`field\`, but the real name is fieldErrors`);
    }
  }
  if (described === 0) problems.push("no description of the error body was found in the documents");
  check(g, "The error body described in the documents has the fields the code really returns", problems, { note: `${described} descriptions checked` });
}

{
  const g = "0. Sanity";
  let tableCount = 0, rowCount = 0, taskRefs = 0, decisionRefs = 0, reqRefs = 0, fileTokens = 0;
  for (const f of DOCS) {
    for (const t of tables(f)) { tableCount++; rowCount += t.rows.length; }
    for (const l of scan(f)) {
      if (l.inFence) continue;
      taskRefs += idsIn(l.text, /\bT\d{2}[a-z]?\b/g).length;
      decisionRefs += idsIn(l.text, /\bD-\d+\b/g).length;
      reqRefs += idsIn(l.text, /\b(?:N?FR)-\d+(?:\.\d+)?[a-d]?\b/g).length;
      fileTokens += [...l.text.matchAll(/`([^`\n]+\.(?:md|ts|tsx|mts|mjs|java|json|ya?ml|sql|tsv|properties|xml|css))`/gi)].length;
    }
  }
  // The floors sit well below today's real sizes (31 tables, 255 rows, ...). They exist to catch a parser
  // that has silently stopped finding things, not to demand growth.
  const floor = { tables: [tableCount, 25], "table rows": [rowCount, 200], "task references": [taskRefs, 80], "decision references": [decisionRefs, 40], "requirement references": [reqRefs, 100], "file references": [fileTokens, 25], tasks: [plan.tasks.length, 40], decisions: [decisions.size, 15], "functional requirements": [requirements.fr.size, 25], "non-functional requirements": [requirements.nfr.size, 10] };
  const problems = Object.entries(floor).filter(([, [have, need]]) => have < need).map(([name, [have, need]]) => `only ${have} ${name} were found (expected at least ${need}); a parser is probably broken, so the other checks cannot be trusted`);
  check(g, "The checker is reading real content (nothing silently empty)", problems, { note: `${DOCS.length} documents, ${tableCount} tables, ${rowCount} rows, ${taskRefs} task / ${decisionRefs} decision / ${reqRefs} requirement / ${fileTokens} file references` });
  results.unshift(results.pop());
}
// =====================================================================
// output
// =====================================================================
const order = ["pass", "warn", "fail", "skip"];
const symbol = { pass: "  ok  ", warn: " warn ", fail: " FAIL ", skip: " skip " };
let lastGroup = "";
for (const r of quiet ? results.filter((x) => x.status !== "pass") : results) {
  if (r.group !== lastGroup) { console.log(`\n${r.group}`); lastGroup = r.group; }
  console.log(`${symbol[r.status]} ${r.name}${r.note ? `  (${r.note})` : ""}`);
  if (r.status !== "pass") for (const p of r.problems.slice(0, 12)) console.log(`         - ${p}`);
  if (r.status !== "pass" && r.problems.length > 12) console.log(`         ... and ${r.problems.length - 12} more`);
}
const count = (s) => results.filter((r) => r.status === s).length;
if (quiet) console.log("(quiet: passing checks hidden)");
console.log(`\nDocument checks: ${count("pass")} passed, ${count("warn")} warnings, ${count("fail")} failed, ${count("skip")} skipped (${results.length} total)\n`);

// What state each task is in, taken from the Progress table (tasks not listed there have not been started).
const progress = {};
{
  const table = tables("impl-plan.md").find((t) => /^Task$/i.test(t.header[0]) && /^Status$/i.test(t.header[1] ?? ""));
  for (const r of table?.rows ?? []) {
    const status = /^Done/i.test(r.cells[1]) ? "Done" : /Removed/i.test(r.cells[1]) ? "Removed" : /On hold/i.test(r.cells[1]) ? "On hold" : /Partial/i.test(r.cells[1]) ? "Partly done" : /not run|Written/i.test(r.cells[1]) ? "Written, not run" : r.cells[1];
    for (const id of idsIn(r.cells[0], /T\d+[a-z]?/g)) progress[id] = status;
  }
}

mkdirSync(reportsDir, { recursive: true });
writeFileSync(path.join(reportsDir, "docs-results.json"), JSON.stringify({ results: [...results], traceability: results.traceability, progress, plan: { tasks: plan.tasks.length, removed: [...plan.removed] } }, null, 2));
process.exit(count("fail") === 0 ? 0 : 1);
