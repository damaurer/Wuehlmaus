import { expect, test } from '@playwright/test';
import { ABLAGE, PASSWORT, istSchritt, meldeAn, punkt } from './hilfen';

const GERAET = process.env['WUEHLMAUS_GERAET'] ?? 'host.docker.internal';
const SICHERUNG = process.env['WUEHLMAUS_SICHERUNG'];
const SCHLUESSEL = 'erfundener-schluessel-471';

/** Nach dem Neustart des Backends, der Hauptschlüssel ist jetzt da. */
test('nach einem Neustart geht es beim nächsten Schritt weiter bis zum Abschluss', async ({
  page,
  browser,
}) => {
  await meldeAn(page, 'pruefung');
  await istSchritt(page, 'Einrichtung: Schritt 3 von 5');

  await page.getByRole('button', { name: 'Zurück' }).click();
  await istSchritt(page, 'Einrichtung: Schritt 2 von 5');
  await expect(punkt(page, 'Hauptschlüssel')).toContainText('in Ordnung');
  await expect(punkt(page, 'Dateiablage')).toContainText(ABLAGE || 'Volume von Docker', {
    timeout: 20_000,
  });
  await page.getByRole('button', { name: 'Weiter', exact: true }).click();

  await istSchritt(page, 'Einrichtung: Schritt 3 von 5');
  await page.getByRole('button', { name: 'LLM einstellen' }).click();
  await page.locator('input[name=adresse]').fill(`http://${GERAET}:1`);
  await page.locator('input[name=modell]').fill('probe');
  await page.locator('input[name=schluessel]').fill(SCHLUESSEL);
  await page.getByRole('button', { name: 'Speichern und testen' }).click();
  await page.getByRole('button', { name: 'Weiter', exact: true }).click();

  await istSchritt(page, 'Einrichtung: Schritt 4 von 5');
  await page.getByRole('button', { name: 'Zurück' }).click();
  await istSchritt(page, 'Einrichtung: Schritt 3 von 5');
  await page.getByRole('button', { name: 'LLM ändern' }).click();
  await expect(page.locator('input[name=adresse]')).toHaveValue(`http://${GERAET}:1/v1`);
  await expect(page.locator('input[name=schluessel]')).toHaveValue('');
  expect(await page.content()).not.toContain(SCHLUESSEL);
  expect(await (await page.request.get('/api/llm')).text()).not.toContain(SCHLUESSEL);
  await page.getByRole('button', { name: 'Weiter', exact: true }).click();

  await istSchritt(page, 'Einrichtung: Schritt 4 von 5');
  await expect(page.getByRole('button', { name: 'Nur ich nutze die Wühlmaus' })).toBeVisible();
  await page.getByRole('button', { name: 'Person anlegen' }).click();
  await page.locator('input[name=name]').fill('Max');
  await page.locator('input[name=anmeldename]').fill('max');
  await page.locator('input[name=passwort]').fill('vorlaeufig-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Konto anlegen' }).click();
  await page.getByRole('button', { name: 'Weiter', exact: true }).click();

  await istSchritt(page, 'Einrichtung: Schritt 5 von 5');
  if (SICHERUNG) {
    await expect(page.getByText(SICHERUNG)).toBeVisible();
  }
  await page.getByRole('button', { name: 'Hierhin sichern' }).click();
  await expect(page.getByText(/^Letzte Sicherung: /)).toBeVisible({ timeout: 30_000 });
  await page.getByRole('button', { name: 'Weiter', exact: true }).click();

  await istSchritt(page, 'Einrichtung: Abschluss');
  await expect(page.getByText('Alles ist eingerichtet.')).toBeVisible();
  await page.getByRole('button', { name: 'Wühlmaus benutzen' }).click();
  await expect(page.getByRole('heading', { name: 'Assistent', level: 1 })).toBeVisible();

  await page.goto('/einstellungen');
  await expect(page.getByRole('heading', { name: 'Einstellungen', level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Einrichtung öffnen' }).click();
  await istSchritt(page, 'Einrichtung: Abschluss');

  // Wer kein Verwalter ist, bekommt davon nichts zu sehen.
  const context = await browser.newContext({
    baseURL: test.info().project.use.baseURL,
    locale: 'de-DE',
    viewport: page.viewportSize(),
  });
  const max = await context.newPage();
  await meldeAn(max, 'max', 'vorlaeufig-fuer-die-pruefung');
  await max.locator('input[name=bisher]').fill('vorlaeufig-fuer-die-pruefung');
  await max.locator('input[name=neu]').fill(PASSWORT);
  await max.getByRole('button', { name: 'Passwort festlegen' }).click();
  await expect(max.getByRole('heading', { name: 'Assistent', level: 1 })).toBeVisible();
  await max.goto('/einstellungen');
  await expect(max.locator('app-mein-konto')).toBeVisible();
  await expect(max.getByText('Einrichtung')).toHaveCount(0);
  expect((await max.request.get('/api/einrichtung')).status()).toBe(403);
  await context.close();
});
