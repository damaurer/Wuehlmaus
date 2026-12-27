import { defineConfig } from '@playwright/test';

/** Prüft die laufende Anwendung im Browser. `deploy/pruefung/betrieb.sh` startet sie dafür. */
export default defineConfig({
  testDir: 'browsertest',
  // Braucht eine leere Installation, siehe playwright.einrichtung.config.ts.
  testIgnore: 'einrichtung/**',
  outputDir: 'browsertest/ergebnis',
  forbidOnly: true,
  workers: 1,
  reporter: 'list',
  use: {
    baseURL: process.env['WUEHLMAUS_ADRESSE'] ?? 'http://localhost:4200',
    browserName: 'chromium',
    locale: 'de-DE',
  },
  projects: [
    { name: 'PC', use: { viewport: { width: 1280, height: 800 } } },
    {
      name: 'Handy',
      use: { viewport: { width: 360, height: 740 }, hasTouch: true, isMobile: true },
    },
  ],
});
