/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  return {
    plugins: [react()],
    build: {
      rolldownOptions: {
        output: {
          codeSplitting: {
            groups: [
              { name: 'mantine', test: /node_modules[\\/]@mantine/, priority: 3 },
              {
                name: 'oidc',
                test: /node_modules[\\/](oidc-client-ts|react-oidc-context)/,
                priority: 2,
              },
              {
                name: 'react',
                test: /node_modules[\\/](react|react-dom|react-router|react-router-dom|scheduler)[\\/]/,
                priority: 1,
              },
            ],
          },
        },
      },
    },
    server: {
      port: 5173,
      proxy: {
        '/api': { target: env.VITE_GATEWAY_URL || 'http://localhost:8080', changeOrigin: true },
      },
    },
    test: {
      globals: true,
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts', './src/notifications/bell.testSetup.ts'],
      css: false,
      // Form tests type into many fields, which takes seconds on a busy machine.
      testTimeout: 20_000,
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
          'src/**/*.testSetup.ts',
          'src/**/types.ts',
        ],
        thresholds: { lines: 75 },
      },
    },
  };
});
