import { defineConfig } from '@playwright/test';
import basis from './playwright.config';

/**
 * Führt eine leere Installation durch die Einrichtung. `deploy/pruefung/betrieb.sh` startet das je Breite in zwei
 * Teilen und dazwischen das Backend neu.
 */
export default defineConfig(basis, { testDir: 'browsertest/einrichtung', testIgnore: [] });
