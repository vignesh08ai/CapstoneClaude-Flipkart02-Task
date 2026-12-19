import react from "@vitejs/plugin-react";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) },
  },
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["./src/test/setup.ts"],
    include: ["src/**/*.test.{ts,tsx}"],
    coverage: {
      provider: "v8",
      include: ["src/**/*.{ts,tsx}"],
      exclude: [
        "src/**/*.test.{ts,tsx}",
        "src/test/**",
        "src/**/*.d.ts",
        // These two need a running Next.js server, so scripts/smoke.mjs checks them against a real build instead.
        // (Plain filename patterns: the folder is literally named "[locale]", and square brackets are glob syntax.)
        "**/layout.tsx",
        "**/i18n/request.ts",
      ],
      // skipFull: false lists every file, including fully covered ones, so nothing is hidden from the table.
      // json-summary feeds the verification report (verify/run-all.mjs)
      reporter: [["text", { skipFull: false }], "html", "json-summary"],
      // Raise these as coverage improves; never lower them to make a build pass.
      thresholds: { lines: 97, functions: 95, branches: 92, statements: 97 },
    },
    server: {
      // next-intl imports "next/navigation" without a file extension, which Node's own ESM
      // loader rejects. Letting Vite process the package resolves it the way Next does.
      deps: { inline: ["next-intl"] },
    },
  },
});
