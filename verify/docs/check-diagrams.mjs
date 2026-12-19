// Parses every ```mermaid block in the repository's markdown files with Mermaid's own grammar.
// A diagram with a syntax error shows up as a broken box on GitHub, so this catches it before then.
//
// Note: this proves the diagrams are VALID. It does not draw them, so it cannot tell you whether
// the layout is pleasant to read.
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { JSDOM } from "jsdom";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");

// Mermaid expects a browser. Give it a minimal one.
const dom = new JSDOM("<!DOCTYPE html><html><body></body></html>", { pretendToBeVisual: true });
for (const key of ["window", "document"]) {
  Object.defineProperty(globalThis, key, { value: dom.window[key === "window" ? "self" : key], configurable: true, writable: true });
}
Object.defineProperty(globalThis, "navigator", { value: dom.window.navigator, configurable: true, writable: true });
globalThis.DOMParser = dom.window.DOMParser;
globalThis.Element = dom.window.Element;
globalThis.HTMLElement = dom.window.HTMLElement;
globalThis.SVGElement = dom.window.SVGElement;

const { default: mermaid } = await import("mermaid");
mermaid.initialize({ startOnLoad: false, securityLevel: "strict" });

const files = readdirSync(root).filter((f) => f.endsWith(".md")).sort();
const results = [];

for (const file of files) {
  const lines = readFileSync(path.join(root, file), "utf8").split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    if (!/^```mermaid\s*$/.test(lines[i])) continue;
    const start = i + 1;
    const body = [];
    i++;
    while (i < lines.length && !/^```\s*$/.test(lines[i])) body.push(lines[i++]);
    const closed = i < lines.length;
    const text = body.join("\n");
    const kind = (text.trim().split(/\s+/)[0] ?? "").replace(/\W.*$/, "");
    let ok = closed;
    let error = closed ? "" : "the code block is never closed";
    if (closed) {
      try {
        await mermaid.parse(text);
      } catch (e) {
        ok = false;
        error = String(e?.message ?? e).split("\n").slice(0, 3).join(" | ");
      }
    }
    results.push({ file, line: start, kind, ok, error });
  }
}

for (const r of results) {
  console.log(`${r.ok ? "  ok  " : " FAIL "} ${r.file}:${r.line}  ${r.kind}${r.ok ? "" : `\n         ${r.error}`}`);
}
const failed = results.filter((r) => !r.ok);
console.log(`\n${results.length} diagrams checked, ${failed.length} invalid.`);
if (results.length === 0) {
  console.log("No diagrams found. That is unexpected for this repository.");
  process.exit(1);
}
process.exit(failed.length === 0 ? 0 : 1);
