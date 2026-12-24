import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

const proxy = { '/api': process.env.COMMUNITY_URL ?? 'http://127.0.0.1:8090' };

/** Topluluk ayrı adresten açılan ayrı bir sayfadır: günlüğün oturumuna ve verisine ulaşamaz. */
export default defineConfig({
  plugins: [react()],
  server: { port: 5174, strictPort: true, proxy, open: false, fs: { allow: ['.', '../contract/i18n'] } },
  preview: { port: 5174, strictPort: true, proxy },
  build: { outDir: 'dist-topluluk', rollupOptions: { input: 'topluluk.html' } },
});
