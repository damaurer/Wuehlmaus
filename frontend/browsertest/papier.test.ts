import { type Page, expect, test } from '@playwright/test';

/** Eingeordnet sind die Dokumente seit `eingang.test.ts`, seit `neuigkeiten.test.ts` gehören sie jemand anderem. */
test.beforeEach(async ({ page }) => {
  await page.goto('/ablageorte');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Ablageorte', level: 1 })).toBeVisible();
});

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

async function frage(page: Page, text: string) {
  await page.goto('/assistent');
  await page.locator('textarea').fill(text);
  await page.locator('main form button').last().click();
}

test('Papier gehört in einen Ordner und liegt erst nach der Bestätigung dort', async ({ page }, {
  project,
}) => {
  const titel = `Scan ${project.name}`;
  // Jede Breite hat ihre eigene Kategorie, denn für eine gilt nur eine Regel.
  const kategorie = project.name === 'PC' ? 'Verein' : 'Rente';
  const ort = `Ordner ${kategorie} ${Date.now()}`;

  await page.getByRole('button', { name: 'Ablageort anlegen' }).click();
  await page.getByLabel('Name', { exact: true }).fill(ort);
  await page.getByLabel('Was ist das?').selectOption('Ordner');
  await page.getByRole('button', { name: 'Ablageort speichern' }).click();
  await expect(page.getByText(`„${ort}“ ist angelegt.`)).toBeFocused();
  await page.getByRole('button', { name: ort }).click();
  const regeln = page.locator('app-papierregeln-abschnitt');
  await regeln.getByRole('button', { name: `Regel für ${ort} hinzufügen` }).click();
  await regeln.getByLabel('Kategorie').selectOption(kategorie);
  await passtInDieBreite(page);
  await regeln.getByRole('button', { name: 'Regel speichern' }).click();
  await expect(regeln.getByRole('listitem')).toContainText(kategorie);

  await page.goto('/dokumente?wer=alle&frage=Laubbläser');
  await page.getByRole('link', { name: titel }).click();
  const einordnung = page.locator('app-einordnung-abschnitt');
  await einordnung.getByRole('button', { name: 'Anderen Ordner wählen' }).click();
  await einordnung.getByRole('combobox', { name: 'Kategorie' }).selectOption(kategorie);
  await einordnung.getByRole('button', { name: 'Verschieben' }).click();
  await expect(einordnung).toContainText(` / ${kategorie} / `);
  const original = page.locator('app-original-abschnitt');
  await original.getByRole('button', { name: /^Ablageort (angeben|ändern)$/ }).click();
  await original.getByLabel('Auf Papier, ich weiß nicht wo').check();
  await original.getByRole('button', { name: 'Speichern' }).click();
  await expect(original.getByText(`${ort}, noch nicht bestätigt`)).toBeVisible();
  const nummer = /\d+/.exec(new URL(page.url()).pathname)![0];

  await frage(page, `Wo liegt Dokument ${nummer}?`);
  await expect(
    page.getByText(`soll in ${ort} liegen. Das ist noch nicht bestätigt.`),
  ).toBeVisible();

  await page.goto('/eingang');
  await page.getByRole('link', { name: 'Noch abzuheften' }).click();
  await page.getByRole('button', { name: 'Alle', exact: true }).click();
  const blatt = page.getByRole('listitem').filter({ hasText: `Nr. ${nummer}` });
  await expect(page.getByRole('heading', { name: ort })).toBeVisible();
  await page.getByRole('checkbox', { name: `Auswählen: ${titel}` }).check();
  await page.getByRole('button', { name: 'Anderer Platz: alle ausgewählten' }).click();
  await expect(page.getByLabel('Wo liegt es?').getByRole('option', { name: ort })).toHaveCount(1);
  await passtInDieBreite(page);

  // Der Laufzettel enthält nur, was auf Papier hilft.
  await page.emulateMedia({ media: 'print' });
  await expect(page.getByText(/^Laufzettel vom /)).toBeVisible();
  await expect(blatt).toBeVisible();
  await expect(page.locator('button:visible, input:visible, nav:visible')).toHaveCount(0);
  await page.emulateMedia({ media: 'screen' });

  await blatt.getByRole('button', { name: `Liegt dort: ${titel}` }).click();
  await expect(page.getByText('Bestätigt, ein Dokument liegt an seinem Platz.')).toBeVisible();
  await expect(blatt).toHaveCount(0);
  await frage(page, `Wo liegt Dokument ${nummer}?`);
  await expect(page.getByText(`liegt hier: ${ort}.`)).toBeVisible();

  // Auch im Chat geht es, und das Rückgängigmachen legt es wieder auf die Liste.
  await page.goto(`/dokumente/${nummer}`);
  await page
    .locator('app-verlaufsliste')
    .getByRole('button', { name: 'Rückgängig machen: Original auf Papier' })
    .click();
  await expect(original.getByText(`${ort}, noch nicht bestätigt`)).toBeVisible();
  await frage(page, `Ich habe Dokument ${nummer} abgeheftet`);
  const karte = page.locator('app-aktionskarte').last();
  await expect(karte.getByText(`liegt in ${ort}`)).toBeVisible();
  await passtInDieBreite(page);
  await karte.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte.getByRole('button', { name: 'Rückgängig machen' })).toBeVisible();
  await page.goto(`/dokumente/${nummer}`);
  await expect(original.getByText(/Bestätigt von .+ am \d/)).toBeVisible();

  await page.goto('/ablageorte');
  await page.getByRole('button', { name: ort }).click();
  await regeln.getByRole('button', { name: `Entfernen: ${kategorie}` }).click();
  await expect(regeln.getByText('Die Regel ist entfernt.')).toBeVisible();
});
