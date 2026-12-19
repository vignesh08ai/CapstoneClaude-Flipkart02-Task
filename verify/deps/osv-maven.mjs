// Checks every Maven dependency of the backend (including the ones used only by tests) against the public
// OSV vulnerability database (https://osv.dev).
//
// What is sent to osv.dev: the public name and version of each library (for example
// "org.springframework.boot:spring-boot 4.2.1"). Nothing about this project, its code or its data is sent.
//
//   node deps/osv-maven.mjs
//
// Exit code: 0 no known vulnerabilities, 1 vulnerabilities found, 2 could not check (for example offline).
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync, mkdirSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "../..");
const backend = path.join(root, "backend");
const reports = path.resolve(here, "../reports");
mkdirSync(reports, { recursive: true });

const tmp = mkdtempSync(path.join(os.tmpdir(), "storefront-osv-"));
const listFile = path.join(tmp, "dependencies.txt");
try {
  // The leading ".\" matters on Windows: cmd.exe does not always look in the current folder for a bare name.
  const wrapper = process.platform === "win32" ? ".\\mvnw.cmd" : "./mvnw";
  const run = spawnSync(`${wrapper} -B -q dependency:list -DincludeScope=test "-DoutputFile=${listFile}"`, { cwd: backend, shell: true, encoding: "utf8", timeout: 300_000 });
  if (run.status !== 0) {
    console.log(`Could not list the dependencies (mvnw exit ${run.status}).\n${(run.stdout + run.stderr).slice(-400)}`);
    process.exit(2);
  }

  // lines look like:   group:artifact:jar:version:scope
  const dependencies = readFileSync(listFile, "utf8")
    .split(/\r?\n/)
    .map((l) => l.trim().split(":"))
    .filter((p) => p.length >= 5 && /^\d/.test(p[3]))
    // newer Maven appends text such as "-- module org.junit.jupiter.api (auto)" after the scope
    .map(([group, artifact, , version, scope]) => ({ name: `${group}:${artifact}`, version, scope: scope.split(/\s/)[0] }));
  // --also group:artifact@version adds a library to the check. Used by the self-test to prove a bad one is caught.
  const extra = process.argv.flatMap((arg, i) => (arg === "--also" ? [process.argv[i + 1]] : [])).map((spec) => {
    const [name, version] = spec.split("@");
    return { name, version, scope: "injected" };
  });
  const unique = [...new Map([...dependencies, ...extra].map((d) => [`${d.name}@${d.version}`, d])).values()];
  console.log(`${unique.length} Maven dependencies found (${unique.filter((d) => d.scope !== "test").length} shipped, ${unique.filter((d) => d.scope === "test").length} test-only)`);
  if (unique.length < 40) {
    console.log("Far fewer dependencies than expected; the list is probably incomplete, so the result cannot be trusted.");
    process.exit(2);
  }

  let response;
  try {
    response = await fetch("https://api.osv.dev/v1/querybatch", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ queries: unique.map((d) => ({ package: { name: d.name, ecosystem: "Maven" }, version: d.version })) }),
      signal: AbortSignal.timeout(60_000),
    });
  } catch (e) {
    console.log(`Could not reach osv.dev (${e.message}). The dependencies were NOT checked.`);
    process.exit(2);
  }
  if (!response.ok) {
    console.log(`osv.dev answered ${response.status}. The dependencies were NOT checked.`);
    process.exit(2);
  }
  const { results } = await response.json();
  const vulnerable = unique.map((d, i) => ({ ...d, ids: (results[i]?.vulns ?? []).map((v) => v.id) })).filter((d) => d.ids.length > 0);
  writeFileSync(path.join(reports, "osv-maven.json"), JSON.stringify({ checked: unique.length, vulnerable }, null, 2));

  if (vulnerable.length === 0) {
    console.log(`No known vulnerabilities in ${unique.length} dependencies.`);
    process.exit(0);
  }
  for (const d of vulnerable) console.log(` FAIL ${d.name} ${d.version} (${d.scope}): ${d.ids.join(", ")}`);
  console.log(`${vulnerable.length} of ${unique.length} dependencies have known vulnerabilities.`);
  process.exit(1);
}
finally {
  rmSync(tmp, { recursive: true, force: true });
}
