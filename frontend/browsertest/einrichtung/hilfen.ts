import { type Page, expect } from '@playwright/test';

export const PASSWORT = 'nur-fuer-die-pruefung';

/** Der eigene Ordner der Dateiablage, leer bei einem Volume. Zu Beginn darf das Backend ihn nicht beschreiben. */
export const ABLAGE = process.env['WUEHLMAUS_ABLAGE']?.includes('/')
  ? process.env['WUEHLMAUS_ABLAGE']
  : '';

export async function istSchritt(page: Page, titel: string) {
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(titel);
  const zuBreit = () =>
    page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
  await expect.poll(zuBreit).toBe(0);
}

export const punkt = (page: Page, name: string) =>
  page.locator('app-geraetepruefung li').filter({ has: page.getByRole('heading', { name }) });

export async function meldeAn(page: Page, anmeldename: string, passwort = PASSWORT) {
  await page.goto('/');
  await page.getByLabel('Anmeldename').fill(anmeldename);
  await page.getByRole('textbox', { name: 'Passwort' }).fill(passwort);
  await page.getByRole('button', { name: 'Anmelden' }).click();
}
