import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";
import { loadEnv } from "vite";

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), "VITE_");
  const backend = env.VITE_API_PROXY_TARGET || "http://localhost:8080";
  return {
    plugins: [react()],
    server: {
      proxy: {
        "/api": { target: backend, changeOrigin: true },
        "/inbox": { target: backend, changeOrigin: true },
      },
    },
    build: {
      rollupOptions: {
        output: {
          manualChunks(id) {
            if (
              id.includes("/node_modules/react/") ||
              id.includes("/node_modules/react-dom/") ||
              id.includes("/node_modules/scheduler/")
            )
              return "react-vendor";
            if (
              id.includes("/node_modules/recharts/") ||
              id.includes("/node_modules/d3-")
            )
              return "charts-vendor";
            if (
              id.includes("/node_modules/framer-motion/") ||
              id.includes("/node_modules/motion-")
            )
              return "motion-vendor";
            if (id.includes("/node_modules/@tanstack/")) return "query-vendor";
          },
        },
      },
    },
    test: { environment: "jsdom", setupFiles: "./src/test/setup.ts" },
  };
});
