// Checks every file tracked by git (or, with --root, every text file in a folder) for text damage:
//   - bytes that are not valid UTF-8
//   - mojibake: UTF-8 text that was read as a Windows code page and saved again, which turns an arrow or a
//     Hindi letter into two or three nonsense Latin characters. This is easy to cause on Windows
//     PowerShell 5.1, whose Get-Content and Set-Content default to the local code page unless
//     -Encoding utf8 is given. (This comment avoids quoting an example, because the check would flag it.)
//   - a byte-order mark at the start of source and document files (the importer tolerates one in data
//     files, but it does not belong in source code)
//   - a U+FFFD replacement character, which means data was already lost
//
//   node docs/check-encoding.mjs
import { execFileSync } from "node:child_process";
import { readFileSync, readdirSync, statSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const rootArg = process.argv.indexOf("--root");
const root = rootArg > -1 ? path.resolve(process.argv[rootArg + 1]) : path.resolve(here, "../..");

const TEXT = /\.(md|ts|tsx|mts|mjs|js|java|json|ya?ml|sql|tsv|properties|xml|css|html|txt|cmd|gitignore|gitattributes)$|^(mvnw|\.gitignore|\.gitattributes)$/i;
const IGNORED = new Set(["node_modules", "target", ".next", ".git", "reports", "coverage", "out"]);

function listFiles() {
  try {
    const out = execFileSync("git", ["ls-files", "-z", "--cached", "--others", "--exclude-standard"], { cwd: root, encoding: "utf8" });
    return out.split("\0").filter(Boolean);
  } catch {
    const all = [];
    (function walk(dir) {
      for (const e of readdirSync(dir)) {
        if (IGNORED.has(e)) continue;
        const full = path.join(dir, e);
        if (statSync(full).isDirectory()) walk(full);
        else all.push(path.relative(root, full).replace(/\\/g, "/"));
      }
    })(root);
    return all;
  }
}

// Typical mojibake: a lead character from the Latin-1 / Windows-1252 range followed by a character that
// UTF-8 would have used as a continuation byte. Written with code points (not the characters
// themselves) so that this file contains no garbled text for the check to trip over:
//   U+00C3 + continuation                     accented Latin letters
//   U+00E2 + U+20AC / U+2020 / U+2122 ...     arrows, quotes, euro, bullets
//   U+00E0 + U+00A4 / U+00A5                  Devanagari (Hindi)
//   U+00C2 + U+00A0..U+00BF                   non-breaking space, currency and other symbols
//   U+00F0 + U+0178                           emoji
const MOJIBAKE = /\u00C3[\u0080-\u00BF]|\u00E2[\u20AC\u2020\u2021\u2122\u0080-\u009F\u201A-\u201E\u2026]|\u00E0[\u00A4\u00A5]|\u00C2[\u00A0-\u00BF]|\u00F0\u0178/;

const problems = [];
let checked = 0;
let nonAscii = 0;
const decoder = new TextDecoder("utf-8", { fatal: true });

for (const rel of listFiles()) {
  if (!TEXT.test(rel) || /package-lock\.json$/.test(rel)) continue;
  const full = path.join(root, rel);
  let bytes;
  try { bytes = readFileSync(full); } catch { continue; }
  checked++;
  let text;
  try {
    text = decoder.decode(bytes);
  } catch {
    problems.push(`${rel}: is not valid UTF-8`);
    continue;
  }
  if (/[^\x00-\x7F]/.test(text)) nonAscii++;
  const isData = /\.tsv$/.test(rel);
  if (!isData && bytes[0] === 0xEF && bytes[1] === 0xBB && bytes[2] === 0xBF) problems.push(`${rel}: starts with a byte-order mark`);
  if (text.includes("\uFFFD")) problems.push(`${rel}: contains the replacement character U+FFFD (text was already lost)`);
  const lines = text.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const m = lines[i].match(MOJIBAKE);
    if (m) {
      problems.push(`${rel}:${i + 1}: garbled text (mojibake) near "${lines[i].slice(Math.max(0, m.index - 12), m.index + 16).trim()}"`);
      break; // one report per file is enough
    }
  }
}

console.log(`${checked} text files checked (${nonAscii} contain non-ASCII text such as Hindi, ₹ and →)`);
if (checked < 100) {
  console.log(`Only ${checked} files were found; expected well over 100. The file list is probably wrong.`);
  process.exit(1);
}
for (const p of problems.slice(0, 40)) console.log(` FAIL ${p}`);
console.log(problems.length === 0 ? "No encoding problems." : `${problems.length} encoding problem(s).`);
process.exit(problems.length === 0 ? 0 : 1);
