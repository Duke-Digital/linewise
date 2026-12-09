import { defineConfig } from 'astro/config';

export default defineConfig({
  site: 'https://linewise.dukedigital.tech',
  trailingSlash: 'never',
  build: {
    format: 'file',            // /privacy.html, served at /privacy by nginx try_files
    inlineStylesheets: 'never', // keeps the Content-Security-Policy free of 'unsafe-inline'
  },
  vite: {
    build: { assetsInlineLimit: 0 },
    server: { fs: { allow: ['..'] } }, // /privacy reads ../docs/PRIVACY.md
  },
});
