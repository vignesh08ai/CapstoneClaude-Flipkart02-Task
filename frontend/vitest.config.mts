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
    server: {
      // next-intl imports "next/navigation" without a file extension, which Node's own ESM
      // loader rejects. Letting Vite process the package resolves it the way Next does.
      deps: { inline: ["next-intl"] },
    },
  },
});
