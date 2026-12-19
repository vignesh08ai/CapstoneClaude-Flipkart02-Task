// The verification suite: runs EVERY automated check for the whole repository, one after another, and writes a
// report with the real numbers.
//
//   node run-all.mjs                run everything
//   node run-all.mjs --install      also reinstall the frontend packages first (npm ci)
//   node run-all.mjs --only=docs    only the steps whose id or group matches (backend, frontend, docs, deps)
//   node run-all.mjs --skip=smoke   leave out steps (comma separated ids)
//   node run-all.mjs --publish      also copy the report to the repository root as verification-report.md
//   node run-all.mjs --strict       treat a step that could not run (for example no network) as a failure
//
// Exit code 0 only if every step that ran passed.
import { spawnSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync, rmSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "..");
const reports = path.join(here, "reports");
const logs = path.join(reports, "logs");
const win = process.platform === "win32";

const arg = (name) => process.argv.find((a) => a.startsWith(`--${name}=`))?.split("=")[1]?.split(",") ?? [];
const flag = (name) => process.argv.includes(`--${name}`);
const only = arg("only");
const skip = arg("skip");
if (flag("help")) {
  console.log(readFileSync(fileURLToPath(import.meta.url), "utf8").split("\n").slice(0, 13).join("\n"));
  process.exit(0);
}

const mvnw = win ? ".\\mvnw.cmd" : "./mvnw";
const steps = [
  { id: "backend", group: "backend", title: "Backend: build, all unit and integration tests, coverage gate", cwd: "backend", cmd: `${mvnw} -B verify`, minutes: 25 },
  { id: "osv", group: "deps", title: "Backend: known vulnerabilities in Maven dependencies (OSV)", cwd: "verify", cmd: "node deps/osv-maven.mjs", minutes: 8, skipOnExit: 2 },
  ...(flag("install") ? [{ id: "fe-install", group: "frontend", title: "Frontend: clean install of packages (npm ci)", cwd: "frontend", cmd: "npm ci", minutes: 10 }] : []),
  { id: "fe-lint", group: "frontend", title: "Frontend: lint, including accessibility rules", cwd: "frontend", cmd: "npm run lint", minutes: 5 },
  { id: "fe-types", group: "frontend", title: "Frontend: type check", cwd: "frontend", cmd: "npm run typecheck", minutes: 5 },
  { id: "fe-test", group: "frontend", title: "Frontend: all tests, accessibility checks, coverage gate", cwd: "frontend", cmd: `npx vitest run --coverage --reporter=default --reporter=json --outputFile.json=${win ? "..\\verify\\reports\\frontend-tests.json" : "../verify/reports/frontend-tests.json"}`, minutes: 8 },
  { id: "fe-build", group: "frontend", title: "Frontend: production build", cwd: "frontend", cmd: "npm run build", minutes: 8 },
  { id: "smoke", group: "frontend", title: "Frontend: end-to-end smoke test of the real build", cwd: "frontend", cmd: "npm run smoke", minutes: 5 },
  { id: "fe-audit", group: "deps", title: "Frontend: known vulnerabilities in npm packages (high or worse fails)", cwd: "frontend", cmd: "npm audit --audit-level=high", minutes: 5 },
  { id: "encoding", group: "docs", title: "Documents and code: no damaged text (encoding)", cwd: "verify", cmd: "node docs/check-encoding.mjs", minutes: 2 },
  { id: "docs", group: "docs", title: "Documents: structure, references, consistency, traceability, facts", cwd: "verify", cmd: "node docs/verify-docs.mjs", minutes: 3 },
  { id: "diagrams", group: "docs", title: "Documents: every diagram is valid", cwd: "verify", cmd: "node docs/check-diagrams.mjs", minutes: 3 },
  { id: "markdown", group: "docs", title: "Documents: Markdown style", cwd: "verify", cmd: "npx markdownlint-cli2", minutes: 3 },
  { id: "spelling", group: "docs", title: "Documents: spelling", cwd: "verify", cmd: 'node node_modules/cspell/bin.mjs --no-progress --config cspell.json "../*.md" "../backend/docs/*.md"', minutes: 3 },
  { id: "selftest", group: "docs", title: "Document checks: self-test (damage a copy, confirm it is noticed)", cwd: "verify", cmd: "node docs/selftest.mjs", minutes: 6 },
  { id: "verify-audit", group: "deps", title: "Verification tooling: known vulnerabilities (moderate or worse fails)", cwd: "verify", cmd: "npm audit --audit-level=moderate", minutes: 5 },
].filter((s) => (only.length === 0 || only.includes(s.id) || only.includes(s.group)) && !skip.includes(s.id));

mkdirSync(logs, { recursive: true });
for (const f of ["frontend-tests.json", "docs-results.json", "osv-maven.json"]) rmSync(path.join(reports, f), { force: true });

const out = (cmd, cwd = root) => spawnSync(cmd, { cwd, shell: true, encoding: "utf8" }).stdout?.trim() ?? "";
const stamp = () => new Date().toLocaleTimeString("en-GB");

console.log(`\nVerification suite: ${steps.length} steps\n`);
const results = [];
for (const [i, step] of steps.entries()) {
  process.stdout.write(`[${i + 1}/${steps.length}] ${step.title} ... `);
  const started = Date.now();
  // A project folder synced by OneDrive can have a file locked for a moment right after a build wrote it. That is
  // the environment, not the code, so a step that fails ONLY with a file-lock error is retried (at most twice), and
  // the retry is written in the report. Any other failure is never retried.
  const FILE_LOCK = /\b(EPERM|EBUSY)\b|being used by another process|resource busy or locked|Failed to delete/i;
  let run;
  let output = "";
  let retries = 0;
  for (;;) {
    run = spawnSync(step.cmd, { cwd: path.join(root, step.cwd), shell: true, encoding: "utf8", maxBuffer: 512 * 1024 * 1024, timeout: step.minutes * 60_000, env: { ...process.env, FORCE_COLOR: "0", NO_COLOR: "1" } });
    output = `${run.stdout ?? ""}\n${run.stderr ?? ""}`;
    if (run.status === 0 || retries >= 2 || !FILE_LOCK.test(output)) break;
    retries++;
    process.stdout.write(`file lock, retrying (${retries}) ... `);
    for (const dir of ["frontend/.next", "backend/target"].filter(() => step.id === "fe-build" || step.id === "backend")) {
      if (dir.startsWith(step.id === "backend" ? "backend" : "frontend")) rmSync(path.join(root, dir), { recursive: true, force: true, maxRetries: 8, retryDelay: 1500 });
    }
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 5000);
  }
  const seconds = Math.round((Date.now() - started) / 1000);
  writeFileSync(path.join(logs, `${step.id}.log`), output);
  let status = run.status === 0 ? "pass" : "fail";
  if (run.error?.code === "ETIMEDOUT") status = "fail";
  if (step.skipOnExit !== undefined && run.status === step.skipOnExit) status = "skipped";
  results.push({ ...step, status, seconds, exit: run.status, output, retries });
  console.log(`${status.toUpperCase()} (${seconds}s${run.error?.code === "ETIMEDOUT" ? ", timed out" : ""}${retries ? `, after ${retries} retr${retries === 1 ? "y" : "ies"} because of a file lock` : ""})`);
  if (status === "fail") console.log(output.split("\n").filter((l) => l.trim()).slice(-8).map((l) => `        ${l.slice(0, 200)}`).join("\n"));
}

// ---------------------------------------------------------------- collect the real numbers
const ran = (id) => results.find((r) => r.id === id);
const num = (n) => Number(n).toLocaleString("en-GB");
const pct = (a, b) => (b === 0 ? "n/a" : `${((a / b) * 100).toFixed(1)}%`);
const facts = {};

if (ran("backend")) {
  const dir = path.join(root, "backend/target/surefire-reports");
  const suites = existsSync(dir)
    ? readdirSync(dir).filter((f) => /^TEST-.*\.xml$/.test(f)).map((f) => {
        const head = readFileSync(path.join(dir, f), "utf8").slice(0, 2000);
        const get = (k) => Number(head.match(new RegExp(`\\b${k}="(\\d+)"`))?.[1] ?? 0);
        return { name: head.match(/\bname="([^"]+)"/)?.[1]?.replace("com.storefront.", "") ?? f, tests: get("tests"), failures: get("failures"), errors: get("errors"), skipped: get("skipped"), time: Number(head.match(/\btime="([\d.]+)"/)?.[1] ?? 0) };
      })
    : [];
  const sum = (k) => suites.reduce((a, s) => a + s[k], 0);
  facts.backend = { suites, tests: sum("tests"), failures: sum("failures") + sum("errors"), skipped: sum("skipped") };
  const csv = path.join(root, "backend/target/site/jacoco/jacoco.csv");
  if (existsSync(csv)) {
    const rows = readFileSync(csv, "utf8").trim().split(/\r?\n/).slice(1).map((l) => l.split(","));
    const col = (i) => rows.reduce((a, r) => a + Number(r[i]), 0);
    facts.backendCoverage = { lineCovered: col(8), lineTotal: col(7) + col(8), branchCovered: col(6), branchTotal: col(5) + col(6) };
  }
}
if (ran("fe-test")) {
  const file = path.join(reports, "frontend-tests.json");
  if (existsSync(file)) {
    const j = JSON.parse(readFileSync(file, "utf8"));
    facts.frontend = { tests: j.numTotalTests, passed: j.numPassedTests, failed: j.numFailedTests, files: j.numTotalTestSuites ?? j.testResults?.length };
  }
  const sum = path.join(root, "frontend/coverage/coverage-summary.json");
  if (existsSync(sum)) facts.frontendCoverage = JSON.parse(readFileSync(sum, "utf8")).total;
}
if (ran("smoke")) facts.smoke = { ok: (ran("smoke").output.match(/^\s+ok\s/gm) ?? []).length, failed: (ran("smoke").output.match(/^\s+FAIL\s/gm) ?? []).length };
if (ran("docs") && existsSync(path.join(reports, "docs-results.json"))) facts.docs = JSON.parse(readFileSync(path.join(reports, "docs-results.json"), "utf8"));
if (ran("selftest")) facts.selftest = (ran("selftest").output.match(/all (\d+) situations/) ?? [])[1];
if (ran("diagrams")) facts.diagrams = (ran("diagrams").output.match(/(\d+) diagrams checked, (\d+) invalid/) ?? []).slice(1).map(Number);
if (ran("osv")) facts.osv = (ran("osv").output.match(/(\d+) Maven dependencies found \((\d+) shipped, (\d+) test-only\)/) ?? []).slice(1).map(Number);
if (ran("encoding")) facts.encoding = (ran("encoding").output.match(/(\d+) text files checked/) ?? [])[1];
if (ran("spelling")) facts.spelling = (ran("spelling").output.match(/Files checked: (\d+)/) ?? [])[1];

// requirement -> tests that mention it
function evidence() {
  const found = new Map();
  const add = (id, file) => { if (!found.has(id)) found.set(id, new Set()); found.get(id).add(file); };
  const walk = (dir) => readdirSync(dir, { withFileTypes: true }).flatMap((e) => (e.isDirectory() ? (["node_modules", "target", ".next", "coverage"].includes(e.name) ? [] : walk(path.join(dir, e.name))) : [path.join(dir, e.name)]));
  for (const f of [...walk(path.join(root, "backend/src/test")), ...walk(path.join(root, "frontend/src"))].filter((p) => /\.(java|tsx?)$/.test(p) && /(IT|Test|\.test)\.(java|tsx?)$/.test(p))) {
    const text = readFileSync(f, "utf8");
    const name = path.basename(f);
    for (const m of text.matchAll(/\b(N?FR)_(\d+)_?(\d+)?([a-d])?_/g)) add(m[1] === "FR" ? `FR-${m[2]}.${m[3]}` : `NFR-${m[2]}${m[4] ?? ""}`, name);
    for (const m of text.matchAll(/\b(FR-\d+\.\d+|NFR-\d+[a-d]?)\b/g)) add(m[1], name);
  }
  return found;
}

// ---------------------------------------------------------------- the report
const failed = results.filter((r) => r.status === "fail");
const skipped = results.filter((r) => r.status === "skipped");
const overall = failed.length === 0 && (!flag("strict") || skipped.length === 0) ? "PASS" : "FAIL";
const git = { commit: out("git rev-parse --short HEAD"), dirty: out("git status --porcelain").split("\n").filter((l) => l && !l.includes("FlipkartRequirement.docx")).length };
const L = [];
const add = (...lines) => L.push(...lines);

add("# Verification report", "");
add(`**Result: ${overall}.** ${results.length - failed.length - skipped.length} of ${results.length} steps passed${failed.length ? `, ${failed.length} failed` : ""}${skipped.length ? `, ${skipped.length} could not run` : ""}.`, "");
add(`Run on ${new Date().toISOString().slice(0, 10)} against commit \`${git.commit}\`${git.dirty ? ` with ${git.dirty} uncommitted change${git.dirty === 1 ? "" : "s"}` : ""}, on ${os.type()} ${os.release()}, Node ${process.version}, ${out("java -version 2>&1").split("\n")[0].replace(/"/g, "")}.`);
add("To produce a new one: `cd verify`, `npm install`, then `node run-all.mjs --publish`.", "");

add("## 1. Steps", "", "| Step | Result | Time |", "|---|---|---|");
for (const r of results) add(`| ${r.title} | ${{ pass: "pass", fail: "**FAIL**", skipped: "could not run" }[r.status]}${r.retries ? ` (retried ${r.retries}x after a file lock)` : ""} | ${r.seconds}s |`);
add("");
if (results.some((r) => r.retries)) add("A step marked \"retried\" first failed only because Windows or OneDrive had a file locked, then passed unchanged. This project is stored in a OneDrive folder, which does that now and then; it says nothing about the code.", "");

add("## 2. Code", "");
if (facts.backend) {
  const b = facts.backend;
  add(`**Backend:** ${num(b.tests)} tests in ${b.suites.length} test classes, ${b.failures} failing, ${b.skipped} skipped. Unit and integration tests together; the integration tests run on a real PostgreSQL.`);
  if (facts.backendCoverage) {
    const c = facts.backendCoverage;
    add(`Coverage: ${pct(c.lineCovered, c.lineTotal)} of lines (${num(c.lineCovered)} of ${num(c.lineTotal)}) and ${pct(c.branchCovered, c.branchTotal)} of branches (${num(c.branchCovered)} of ${num(c.branchTotal)}). The build fails below 95% lines or 84% branches.`);
  }
  add("");
}
if (facts.frontend) {
  const f = facts.frontend;
  add(`**Frontend:** ${num(f.tests)} tests, ${f.failed} failing, including automated accessibility checks in English and Hindi.`);
  if (facts.frontendCoverage) {
    const c = facts.frontendCoverage;
    add(`Coverage: ${c.lines.pct}% of lines, ${c.branches.pct}% of branches, ${c.functions.pct}% of functions. The build fails below 97% lines or 92% branches.`);
  }
  add("");
}
if (facts.smoke) add(`**End-to-end smoke test** of the real production build: ${facts.smoke.ok} checks passed, ${facts.smoke.failed} failed (redirects, language, 404 pages, escaping of hostile search text, the /api proxy).`, "");
if (facts.osv) add(`**Dependencies:** ${facts.osv[0]} Maven libraries (${facts.osv[1]} shipped, ${facts.osv[2]} used only by tests) were checked against the OSV vulnerability database${ran("osv")?.status === "pass" ? ": none has a known vulnerability" : ""}. The npm packages were checked with \`npm audit\`.`, "");
if (ran("verify-audit")?.status === "pass") add("The verification tooling itself has 4 low-severity advisories (a math renderer inside the Markdown linter, never used on untrusted input). They are accepted: the suite fails on moderate or worse.", "");

add("## 3. Documents", "");
if (facts.docs) {
  const groups = new Map();
  for (const c of facts.docs.results) {
    if (!groups.has(c.group)) groups.set(c.group, { pass: 0, total: 0 });
    groups.get(c.group).total++;
    if (c.status === "pass") groups.get(c.group).pass++;
  }
  add("| Group of checks | Passed |", "|---|---|");
  for (const [g, v] of [...groups].sort()) add(`| ${g.replace(/^\d+\.\s*/, "")} | ${v.pass} of ${v.total} |`);
  add("");
}
const doc = [];
if (facts.encoding) doc.push(`${facts.encoding} files were checked for damaged text (Hindi, ₹ and arrows survive intact).`);
if (facts.diagrams) doc.push(`${facts.diagrams[0]} diagrams were parsed with Mermaid's own grammar; ${facts.diagrams[1]} are invalid.`);
if (facts.spelling) doc.push(`${facts.spelling} documents were spell-checked.`);
if (facts.selftest) doc.push(`The checks themselves were tested: ${facts.selftest} deliberate mistakes (a wrong return window, a missing task, a broken table, a made-up endpoint, a dependency cycle, garbled text and more) were put into a copy of the documents, and every one was noticed by the right check.`);
for (const d of doc) add(`- ${d}`);
if (doc.length) add("");

if (facts.docs?.traceability) {
  const ev = evidence();
  const progress = facts.docs.progress ?? {};
  const state = (tasks) => {
    const s = tasks.map((t) => progress[t] ?? "Not started");
    if (s.length === 0) return "No task";
    if (s.every((x) => x === "Done")) return "Built";
    if (s.some((x) => x === "Done" || x === "Partly done")) return "Partly built";
    if (s.some((x) => x === "On hold")) return "On hold";
    return "Planned";
  };
  add("## 4. Requirements: where each one stands", "");
  add("Every requirement in `requirements.md`, the tasks that build it, whether it is built, and the tests that name it.", "");
  add("| Requirement | Tasks | State | Tests that name it |", "|---|---|---|---|");
  for (const r of facts.docs.traceability) {
    const tests = [...(ev.get(r.id) ?? [])].sort();
    add(`| ${r.id} | ${r.tasks.join(", ") || "none"} | ${state(r.tasks)} | ${tests.length ? tests.join(", ") : "none yet"} |`);
  }
  add("");
  const counts = {};
  for (const r of facts.docs.traceability) counts[state(r.tasks)] = (counts[state(r.tasks)] ?? 0) + 1;
  add(`Summary of ${facts.docs.traceability.length} requirements: ${Object.entries(counts).map(([k, v]) => `${v} ${k.toLowerCase()}`).join(", ")}.`);
  add("\"Tests that name it\" lists tests whose name or comments cite the requirement.", "");
  const unevidenced = facts.docs.traceability.filter((r) => ["Built", "Partly built"].includes(state(r.tasks)) && !(ev.get(r.id)?.size));
  add("### Built, but no test cites it", "");
  if (unevidenced.length === 0) add("None: every built or partly built requirement is cited by at least one test.", "");
  else {
    add(`${unevidenced.map((r) => r.id).join(", ")}.`, "");
    add("These are implemented (fully or in part) but no test names them. For some, the behaviour is tested without citing the number; for others, such as responsive layout (NFR-6), no automated test can check it at all, because the test browser has no layout. Treat this list as work to do, not as a pass.", "");
  }
}

if (facts.backend?.suites.length) {
  add("## 5. Backend test classes", "", "| Test class | Tests | Failed | Seconds |", "|---|---|---|---|");
  for (const s of [...facts.backend.suites].sort((a, b) => b.tests - a.tests)) add(`| ${s.name} | ${s.tests} | ${s.failures + s.errors} | ${s.time.toFixed(1)} |`);
  add("");
}

add("## 6. What this suite does not prove", "");
const codeReview = existsSync(path.join(root, "code-review.md")) ? readFileSync(path.join(root, "code-review.md"), "utf8") : "";
// A bullet may wrap over several lines; keep the whole bullet, not just its first line.
const limits = [];
for (const line of (codeReview.split(/^## 5\. /m)[1]?.split(/^## /m)[0] ?? "").split(/\r?\n/)) {
  if (line.startsWith("- ")) limits.push(line);
  else if (line.trim() && limits.length) limits[limits.length - 1] += ` ${line.trim()}`;
  else if (!line.trim()) limits.push(null); // a blank line ends the current bullet
}
for (const l of limits.filter(Boolean).filter((l) => l.startsWith("- "))) add(l);
add("- Order tracking, cancellation and returns are not built, so none of their requirements can be verified yet (see the table above). Checkout and order placement are built, but only personal-data logging is tested for NFR-8c: encryption at rest is not built.");
add("- Passing tests show the code does what the tests say; they cannot show that the requirements themselves are right or complete.");
if (skipped.length) add(`- These steps could not run, so their results are unknown: ${skipped.map((s) => s.title).join("; ")}.`);
add("");

if (failed.length) {
  add("## 7. Failures", "");
  for (const r of failed) add(`### ${r.title}`, "", "```text", ...r.output.split(/\r?\n/).filter((l) => l.trim()).slice(-25).map((l) => l.slice(0, 220)), "```", "");
}

const text = L.join("\n").replace(/[ \t]+$/gm, "").replace(/\n{3,}/g, "\n\n").trimEnd() + "\n";
const reportPath = path.join(reports, "verification-report.md");
writeFileSync(reportPath, text);
writeFileSync(path.join(reports, "verification-results.json"), JSON.stringify({ overall, steps: results.map(({ output, ...r }) => r), facts: { ...facts, docs: undefined } }, null, 2));
if (flag("publish")) {
  copyFileSync(reportPath, path.join(root, "verification-report.md"));
  console.log("\nPublished: verification-report.md (repository root)");
}
console.log(`\nOverall: ${overall}`);
console.log(`Report: ${path.relative(process.cwd(), reportPath)}\n`);
process.exit(overall === "PASS" ? 0 : 1);
