/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  return {
    plugins: [react()],
    server: {
      port: 5173,
      proxy: {
        '/api': { target: env.VITE_GATEWAY_URL || 'http://localhost:8080', changeOrigin: true },
      },
    },
    test: {
      globals: true,
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      css: false,
      coverage: {
        provider: 'v8',
        include: ['src/**/*.{ts,tsx}'],
        // ADR-0013: entry point, generated code, type-only files and test utilities are excluded.
        exclude: [
          'src/main.tsx',
          'src/vite-env.d.ts',
          'src/api/generated/**',
          'src/test/**',
          'src/**/*.test.{ts,tsx}',
          'src/**/types.ts',
        ],
        thresholds: { lines: 75 },
      },
    },
  };
});
