import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// Spring arka ucu 8080 portunu dinler.
const proxy = { '/api': process.env.API_URL ?? 'http://127.0.0.1:8080' };

export default defineConfig({
  plugins: [react()],
  server: { proxy },
  preview: { proxy },
  test: { environment: 'jsdom' },
});
