import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (/\/node_modules\/(@chakra-ui|@emotion)\//.test(id)) return "ui-vendor";
          if (id.includes("/node_modules/lucide-react/")) return "icons";
        },
      },
    },
  },
  server: {
    port: 5173,
    proxy: {
      "/api/v1": "http://localhost:8080",
      "/dashboard": {
        target: "http://localhost:8080",
        changeOrigin: true,
      },
    },
  },
});
