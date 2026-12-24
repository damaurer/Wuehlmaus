import { type Page, expect, test } from '@playwright/test';

/** Eingeordnet hat die Dokumente das erfundene LLM aus `assistent.test.ts`, das vorher läuft. */
test.beforeEach(async ({ page }) => {
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Eingang', level: 1 })).toBeVisible();
});

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('ein Vorschlag lässt sich ändern und auch danach noch einmal', async ({ page }, {
  project,
}) => {
  // Jede Breite hat ihr eigenes Dokument, denn danach ist darüber entschieden.
  const titel = `Scan ${project.name}`;
  const eintrag = page.getByRole('listitem').filter({ hasText: titel });
  await expect(eintrag).toContainText('Gemeinsam / Wohnen / ');
  await expect(eintrag).toContainText('als angenommen');
  await expect(page.getByRole('link', { name: /^Eingang, \d+ offene/ })).toBeVisible();
  await passtInDieBreite(page);

  await eintrag.getByRole('button', { name: `Ändern: ${titel}` }).click();
  await eintrag.getByRole('combobox', { name: 'Kategorie' }).selectOption('Versicherung');
  await passtInDieBreite(page);
  await eintrag.getByRole('button', { name: 'Verschieben' }).click();
  await expect(page.getByText('Das Dokument ist verschoben.')).toBeVisible();
  await expect(eintrag).toHaveCount(0);

  await page.goto('/dokumente?wer=alle&frage=Laubbläser');
  await page.getByRole('link', { name: titel }).click();
  const einordnung = page.locator('app-einordnung-abschnitt');
  await expect(einordnung).toContainText('Gemeinsam / Versicherung / ');
  await expect(einordnung).toContainText('Gewählt von Prüfung');
  await einordnung.getByRole('button', { name: 'Anderen Ordner wählen' }).click();
  await einordnung.getByRole('combobox', { name: 'Kategorie' }).selectOption('Energie');
  await einordnung.getByRole('textbox', { name: 'Jahr des Ordners' }).fill('2019');
  await passtInDieBreite(page);
  await einordnung.getByRole('button', { name: 'Verschieben' }).click();
  await expect(einordnung).toContainText('Gemeinsam / Energie / 2019');
  await expect(einordnung.getByRole('combobox')).toHaveCount(0);

  const verlauf = page.locator('app-verlaufsliste');
  await expect(verlauf).toContainText('Eingeordnet in Gemeinsam / Wohnen');
  await expect(verlauf.getByText(/^Verschoben von Gemeinsam/)).toHaveCount(2);
  await expect(verlauf).toContainText('Es gibt eine neuere Änderung daran');
  await verlauf.getByRole('button', { name: 'Rückgängig machen: Verschoben von' }).click();
  await expect(einordnung).toContainText('Gemeinsam / Versicherung / ');
  await passtInDieBreite(page);

  // Auch das lässt sich zurücknehmen, hier über den Verlauf aller Dokumente.
  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Mach die letzte Änderung rückgängig');
  await page.getByRole('button', { name: 'Senden' }).click();
  await page.getByRole('link', { name: 'Verlauf öffnen' }).last().click();
  await expect(page.getByRole('heading', { name: 'Verlauf', level: 1 })).toBeVisible();
  // Die Datei zieht im Hintergrund um, auch das steht irgendwann hier.
  const letzte = verlauf
    .getByRole('listitem')
    .filter({ hasText: titel })
    .filter({ hasText: 'Rückgängig gemacht: Verschoben von' })
    .first();
  await passtInDieBreite(page);
  await letzte.getByRole('button').click();
  await expect(page.getByText('Rückgängig gemacht.', { exact: true })).toBeVisible();
  await letzte.getByRole('link', { name: titel }).click();
  await expect(einordnung).toContainText('Gemeinsam / Energie / 2019');
});

test('aus einer Änderung ist eine Regel entstanden, sie lässt sich ändern und abschalten', async ({
  page,
}, { project }) => {
  // Gelernt aus dem Dokument, das der Test davor verschoben hat.
  const absender = `Gartenhaus ${project.name}`;
  await page.getByRole('link', { name: 'Gelernte Regeln' }).click();
  await expect(page.getByRole('heading', { name: 'Gelernte Regeln', level: 1 })).toBeVisible();
  const regel = page.getByRole('listitem').filter({ hasText: absender });
  await expect(regel).toContainText('Kategorie: Energie');
  await expect(regel).toContainText('Gelernt aus Dokument');
  await passtInDieBreite(page);

  await regel.getByRole('button', { name: /^Ändern/ }).click();
  await expect(regel.getByRole('combobox', { name: 'Kategorie' })).toHaveValue('Energie');
  await regel.getByRole('combobox', { name: 'Kategorie' }).selectOption('Einkauf');
  await passtInDieBreite(page);
  await regel.getByRole('button', { name: 'Speichern' }).click();
  await expect(page.getByText(`Die Regel zu ${absender} ist geändert.`)).toBeVisible();
  await expect(regel).toContainText('Kategorie: Einkauf');
  await expect(regel).toContainText('Von Hand festgelegt');

  await regel.getByRole('button', { name: /^Abschalten/ }).click();
  await expect(regel).toContainText('Abgeschaltet');
  await regel.getByRole('button', { name: /^Einschalten/ }).click();
  await expect(regel).toContainText('Von Hand festgelegt');

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Was hast du gelernt?');
  await page.getByRole('button', { name: 'Senden' }).click();
  await page.getByRole('link', { name: 'Gelernte Regeln öffnen' }).last().click();
  await expect(regel).toContainText('Kategorie: Einkauf');
});

test('mehrere Vorschläge lassen sich auf einmal bestätigen, und der Chat nennt den Rest', async ({
  page,
}) => {
  const eintraege = page.getByRole('list', { name: 'Offene Vorschläge' }).getByRole('listitem');
  await expect(eintraege.first()).toBeVisible();
  const vorher = await eintraege.count();
  const belege = eintraege.filter({ hasText: 'beleg' });
  await belege.first().getByRole('checkbox').check();
  await expect(page.getByText('1 ausgewählt')).toBeInViewport();
  await page.getByRole('button', { name: 'Passt so: alle ausgewählten' }).click();
  await expect(page.getByText('Der Vorschlag ist bestätigt.')).toBeVisible();
  await expect(eintraege).toHaveCount(vorher - 1);
  await page.getByRole('checkbox', { name: 'Alle auswählen' }).check();
  await expect(page.getByText(`${vorher - 1} ausgewählt`)).toBeVisible();
  await passtInDieBreite(page);

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Was ist neu?');
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.getByText('sind neu eingeordnet')).toBeVisible();
  await passtInDieBreite(page);
  await page.getByRole('link', { name: 'Eingang öffnen' }).click();
  await expect(page.getByRole('heading', { name: 'Eingang', level: 1 })).toBeVisible();
});
