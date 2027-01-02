import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

const proxy = { '/api': process.env.API_URL ?? 'http://127.0.0.1:8080' };

export default defineConfig({
  plugins: [react()],
  // Çeviriler web klasörünün dışındadır (contract/i18n).
  server: { proxy, fs: { allow: ['.', '../contract/i18n', '../contract/emergency-numbers.json'] } },
  preview: { proxy },
  // gorusme.html: telefon uygulamalarının içinde açılan görüşme ekranı.
  // Okuyucu, dil dosyasını adıyla arar (labelPhoto.ts).
  build: { rolldownOptions: { input: ['index.html', 'gorusme.html'], output: { assetFileNames: (file) => (file.names[0]?.endsWith('.traineddata.gz') ? 'assets/[name][extname]' : 'assets/[name]-[hash][extname]') } } },
  test: { environment: 'jsdom' },
});
