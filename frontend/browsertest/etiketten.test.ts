import { type Page, expect, test } from '@playwright/test';
import { readFile } from 'node:fs/promises';

async function meldeAn(page: Page) {
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Dass der gedruckte Code zur Adresse des Orts führt, liest `EtikettenTest` im Backend aus dem PDF. */
test('Etikett drucken, scannen, den Ort damit setzen und den Inhalt sehen', async ({ page }, {
  project,
}) => {
  const name = `Kiste ${project.name} ${Date.now()}`;
  await page.goto('/ablageorte');
  await meldeAn(page);
  await page.getByRole('button', { name: 'Ablageort anlegen' }).click();
  await page.getByLabel('Name', { exact: true }).fill(name);
  await page.getByLabel('Was ist das?').selectOption('Kiste');
  await page.getByRole('button', { name: 'Ablageort speichern' }).click();
  await expect(page.getByText(`„${name}“ ist angelegt.`)).toBeFocused();

  await page.getByRole('link', { name: 'Etiketten drucken' }).click();
  await page.getByRole('checkbox', { name }).check();
  await passtInDieBreite(page);
  const laden = page.waitForEvent('download');
  await page.getByRole('link', { name: '1 Etikett herunterladen' }).click();
  const datei = await laden;
  expect(datei.suggestedFilename()).toBe('Etiketten.pdf');
  expect((await readFile(await datei.path())).subarray(0, 5).toString()).toBe('%PDF-');
  const nummer = Number(new URL(datei.url()).searchParams.get('ort'));

  // Das Foto zeigt ein Etikett mit der Nummer 1. Für die Ansicht ist es das der neuen Kiste.
  await page.route('**/api/orte', async (route) => {
    const antwort = await route.fetch();
    const orte = (await antwort.json()) as { nummer: number }[];
    await route.fulfill({
      json: orte.map((ort) => ({
        ...ort,
        nummer: ort.nummer === nummer ? 1 : ort.nummer + 1000,
      })),
    });
  });
  await page.goto('/dokumente?wer=alle&frage=Laubbläser');
  await page.getByRole('link', { name: `Scan ${project.name}` }).click();
  const original = page.locator('app-original-abschnitt');
  await original.getByRole('button', { name: /^Ablageort (angeben|ändern)$/ }).click();
  await original.getByRole('button', { name: 'Etikett scannen' }).click();
  await original
    .getByLabel('Foto vom Etikett aufnehmen')
    .setInputFiles('browsertest/etikett-foto.jpg');
  await expect(original.getByText(`Gewählt: ${name}`)).toBeVisible();
  await passtInDieBreite(page);
  await original.getByRole('button', { name: 'Speichern' }).click();
  await expect(original.getByText(/Bestätigt von .+ am \d/)).toBeVisible();
  await page.unrouteAll();

  // Wer das Etikett mit der Kamera des Handys scannt, landet hier.
  await page.goto(`/ablageorte/${nummer}?wer=alle`);
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
  await expect(page.getByText('Ein Dokument liegt hier.')).toBeVisible();
  await expect(page.getByRole('link', { name: `Scan ${project.name}` })).toBeVisible();
  await passtInDieBreite(page);
});

test('ohne Anmeldung verrät ein Etikett nichts, danach öffnet es den Ort', async ({ page }, {
  project,
}) => {
  const name = `Ordner geheim ${project.name} ${Date.now()}`;
  await page.goto('/ablageorte');
  await meldeAn(page);
  await page.getByRole('button', { name: 'Ablageort anlegen' }).click();
  await page.getByLabel('Name', { exact: true }).fill(name);
  await page.getByRole('button', { name: 'Ablageort speichern' }).click();
  await page.getByRole('button', { name }).click();
  await page.getByRole('link', { name: `Inhalt von ${name} zeigen` }).click();
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
  const adresse = new URL(page.url()).pathname;
  await page.context().clearCookies();

  const gesehen = async (ziel: string) => {
    await page.goto(ziel);
    await expect(page.getByRole('heading', { name: 'Anmelden' })).toBeVisible();
    return page.locator('body').innerText();
  };
  const vorhanden = await gesehen(adresse);
  expect(vorhanden).not.toContain(name);
  expect(await gesehen('/ablageorte/999999999')).toBe(vorhanden);

  await page.goto(adresse);
  await meldeAn(page);
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
});
