import { expect, test } from '@playwright/test';
import { ABLAGE, PASSWORT, istSchritt, punkt } from './hilfen';

/** Vom ersten Aufruf bis zum Abbruch. Der Hauptschlüssel fehlt noch. */
test('das erste Konto führt in die Einrichtung, sie sagt, was am Gerät fehlt', async ({ page }) => {
  await page.goto('/');
  await istSchritt(page, 'Erstes Konto anlegen');
  await page.getByLabel('Einrichtungscode').fill(process.env['WUEHLMAUS_CODE']!);
  await page.getByLabel('Dein Name').fill('Prüfung');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Konto anlegen' }).click();

  await istSchritt(page, 'Einrichtung: Schritt 2 von 5');
  await expect(page.getByRole('link', { name: 'Assistent' })).toHaveCount(0);
  const schluessel = punkt(page, 'Hauptschlüssel');
  await expect(schluessel).toContainText('Hier fehlt etwas');
  await expect(schluessel.locator('code').nth(1)).toContainText(
    /^sudo chown 10001 .*hauptschluessel$/,
  );
  if (ABLAGE) {
    const ablage = punkt(page, 'Dateiablage');
    await expect(ablage).toContainText('darf den Ordner der Dateiablage nicht lesen und beschrei');
    await expect(ablage.locator('code')).toHaveText([
      `WUEHLMAUS_ABLAGE=${ABLAGE}`,
      `sudo chown 10001 ${ABLAGE}`,
    ]);
  } else {
    await punkt(page, 'Dateiablage').getByText('Eigenen Ordner einstellen').click();
    await expect(page.getByText('WUEHLMAUS_ABLAGE=/mnt/nas/wuehlmaus')).toBeVisible();
  }
  await expect(page.getByRole('button', { name: 'Weiter', exact: true })).toHaveCount(0);

  await page.reload();
  await istSchritt(page, 'Einrichtung: Schritt 2 von 5');
  await page.getByRole('button', { name: 'Überspringen' }).click();
  await istSchritt(page, 'Einrichtung: Schritt 3 von 5');

  // Ohne den Rest ist die App schon benutzbar, und nichts davon geht verloren.
  await page.getByRole('button', { name: 'Später weitermachen' }).click();
  await expect(page.getByRole('heading', { name: 'Assistent', level: 1 })).toBeVisible();
  await page.goto('/einstellungen');
  await istSchritt(page, 'Einrichtung: Schritt 3 von 5');
  await page.getByRole('button', { name: 'Später weitermachen' }).click();
  await expect(page.locator('app-offene-punkte li')).toHaveText([
    'Gerät',
    'LLM',
    'Personen',
    'Sicherung',
  ]);
  await page.getByRole('button', { name: 'Einrichtung fortsetzen' }).click();
  await istSchritt(page, 'Einrichtung: Schritt 3 von 5');
});
