import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

const proxy = { '/api': process.env.API_URL ?? 'http://127.0.0.1:8080' };

export default defineConfig({
  plugins: [react()],
  // Çeviriler web klasörünün dışındadır (contract/i18n).
  server: { proxy, fs: { allow: ['.', '../contract/i18n'] } },
  preview: { proxy },
  test: { environment: 'jsdom' },
});
