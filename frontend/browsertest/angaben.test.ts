import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Ein Schreiben an das Konto der Prüfung. Dessen Name steht direkt über der Anschrift. */
const schreiben = (strasse: string) => `Stadtwerke Beispiel
Werkstraße 1
54321 Beispielstadt

Prüfung
${strasse}
12345 Musterstadt

Guten Tag,
ab Januar ändert sich Ihr Abschlag.
`;

/** Alle Anschriften weg, die anderen Breiten fangen von vorn an. */
async function raeumeAuf(page: Page) {
  const anschrift = page.locator('main section:last-of-type > ul > li').first();
  const meldung = page.locator('p[tabindex="-1"][role=status]');
  const leer = anschrift.getByText('Noch nichts eingetragen');
  const entfernen = anschrift.getByRole('button', { name: 'Entfernen: Anschrift' }).first();
  await page.goto('/einstellungen/angaben');
  await expect(leer.or(entfernen)).toBeVisible();
  let uebrig = await anschrift.locator('strong').count();
  while (uebrig > 0) {
    await entfernen.click();
    await passtInDieBreite(page);
    await anschrift.getByRole('button', { name: 'Ja, entfernen' }).click();
    await expect(meldung).toHaveText('Anschrift: Eintrag entfernt.');
    // Danach lädt die Seite die Liste neu. Bis dahin steht der entfernte Eintrag noch da. Auch zugeklappt stehen die
    // früheren in der Seite.
    await expect(anschrift.locator('strong')).toHaveCount(--uebrig);
    await expect(leer.or(entfernen)).toBeVisible();
  }
}

test('eine Anschrift aus einem Dokument übernehmen, im Chat ändern und entfernen', async ({
  page,
}, { project }) => {
  test.setTimeout(120_000);
  // Buchstaben, denn Straßen haben höchstens vierstellige Hausnummern.
  const zeichen = [...`${Date.now()}`].map((ziffer) => 'abcdefghij'[+ziffer]).join('');
  const strasse = `Weg ${project.name[0]}${zeichen} 7`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.locator('input[multiple]')).toBeAttached();
  await raeumeAuf(page);
  await page.goto('/eingang');
  await page.locator('input[multiple]').setInputFiles([
    {
      name: `Schreiben ${zeichen}.txt`,
      mimeType: 'text/plain',
      buffer: Buffer.from(schreiben(strasse)),
    },
  ]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '1 neues Dokument.',
    { timeout: 30_000 },
  );

  const vorschlag = page.locator('.vorschlaege li').filter({ hasText: strasse });
  // Gelesen wird im Hintergrund.
  await expect(async () => {
    await page.goto('/einstellungen');
    await page.getByRole('link', { name: 'Meine Angaben' }).click();
    await expect(vorschlag).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await passtInDieBreite(page);
  const stelle = await vorschlag.getByRole('link').getAttribute('href');
  expect(stelle).toMatch(/^\/dokumente\/\d+\?seite=1&stelle=\d+-\d+$/);

  const meldung = page.locator('p[tabindex="-1"][role=status]');
  const anschrift = page.locator('main section:last-of-type > ul > li').first();
  await expect(anschrift).toContainText('Noch nichts eingetragen');
  await vorschlag.getByRole('button', { name: 'Stimmt, übernehmen' }).click();
  await expect(meldung).toHaveText('Anschrift eingetragen.');
  await expect(meldung).toBeFocused();
  await expect(vorschlag).toHaveCount(0);
  await expect(anschrift).toContainText(`${strasse}, 12345 Musterstadt`);
  await expect(anschrift).toContainText('Aus dem Dokument');

  await page.goto('/assistent');
  await page.locator('textarea').fill('Wie lautet meine Anschrift?');
  await page.locator('main form button').last().click();
  await expect(page.locator('ol p.text').last()).toHaveText(
    `Anschrift: ${strasse}, 12345 Musterstadt`,
  );
  await passtInDieBreite(page);

  await page.goto('/assistent');
  await page.locator('textarea').fill('Meine neue Anschrift ist Neuer Weg 9, 12346 Musterstadt');
  await page.locator('main form button').last().click();
  await page.getByRole('button', { name: 'Ausführen' }).last().click();
  await expect(page.getByRole('button', { name: 'Rückgängig machen' }).last()).toBeVisible();
  await page.goto('/einstellungen/angaben');
  await expect(anschrift.locator('strong').first()).toHaveText('Neuer Weg 9, 12346 Musterstadt');
  await anschrift.getByText('Frühere Werte (1)').click();
  await expect(anschrift.locator('details')).toContainText(strasse);
  await passtInDieBreite(page);

  // Kurz nach dem Wechsel steht der frühere Wert dabei.
  await page.goto('/assistent');
  await page.locator('textarea').fill('Wie lautet meine Anschrift?');
  await page.locator('main form button').last().click();
  const antwort = page.locator('ol p.text').last();
  await expect(antwort).toContainText('Anschrift: Neuer Weg 9, 12346 Musterstadt');
  await expect(antwort).toContainText('Dieser Wert ist neu, Stand');
  await expect(antwort).toContainText(strasse);
  await passtInDieBreite(page);
  await page.goto('/einstellungen/angaben');

  await anschrift.getByRole('button', { name: 'Anschrift ändern' }).click();
  await expect(anschrift.getByLabel('Anschrift', { exact: true })).toBeFocused();
  await anschrift.getByLabel('Anschrift', { exact: true }).fill('irgendwo');
  await anschrift.getByRole('button', { name: 'Speichern' }).click();
  await expect(anschrift.getByRole('alert')).toContainText('So kann diese Angabe nicht aussehen');
  await passtInDieBreite(page);
  await anschrift.getByRole('button', { name: 'Abbrechen' }).click();

  await raeumeAuf(page);
  await expect(anschrift).toContainText('Noch nichts eingetragen');
});
