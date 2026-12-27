import { type Page, expect, test } from '@playwright/test';

/** Das Konto legt `deploy/pruefung/betrieb.sh` an. */
async function oeffne(page: Page, adresse: string) {
  await page.goto(adresse);
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

test('ein Dokument löschen, zurückholen und endgültig löschen', async ({ page }, { project }) => {
  test.setTimeout(120_000); // Suchen lässt sich das Dokument erst, wenn die Arbeit davor in der Warteschlange fertig ist.
  const wort = `Gartenzwerg${project.name}${Date.now()}`;
  await oeffne(page, '/eingang');
  const auswahl = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: 'Dateien hochladen' }).click();
  await (
    await auswahl
  ).setFiles({
    name: `${wort}.txt`,
    mimeType: 'text/plain',
    buffer: Buffer.from(`Rechnung über einen ${wort}, geliefert am 3. Februar.`),
  });
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '1 neues Dokument.',
    { timeout: 30_000 },
  );
  const treffer = page.getByRole('listitem').filter({ hasText: wort });
  await expect(async () => {
    await page.goto(`/dokumente?wer=alle&frage=${wort}`);
    await expect(treffer.first()).toBeVisible({ timeout: 2_000 });
  }).toPass();
  await treffer.first().locator('h2 a').click();

  const loeschen = page.locator('app-loesch-abschnitt');
  await loeschen.getByRole('button', { name: 'In den Papierkorb' }).click();
  await expect(loeschen.getByText('im Papierkorb').first()).toBeVisible();
  await expect(page.locator('app-einordnung-abschnitt')).toBeHidden();
  await loeschen.getByRole('button', { name: 'Rückgängig machen' }).click();
  await expect(page.locator('app-einordnung-abschnitt')).toBeVisible();
  await loeschen.getByRole('button', { name: 'In den Papierkorb' }).click();
  await loeschen.getByRole('link', { name: 'Papierkorb öffnen' }).click();

  const eintrag = page.locator('main li').filter({ hasText: wort });
  await expect(eintrag).toHaveCount(1);
  await eintrag.getByRole('button', { name: 'Endgültig löschen' }).click();
  await expect(eintrag.getByText('Sicherung')).toBeVisible();
  await eintrag.getByRole('button', { name: 'Endgültig löschen', exact: true }).click();
  await expect(eintrag).toHaveCount(0);

  await page.goto(`/dokumente?wer=alle&frage=${wort}`);
  await expect(page.locator('main h1')).toBeVisible();
  await expect(treffer).toHaveCount(0);
});
