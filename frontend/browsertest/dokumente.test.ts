import { type Page, expect, test } from '@playwright/test';
import { readFile } from 'node:fs/promises';

/** Konto und Dokumente legt `deploy/pruefung/betrieb.sh` an. */
test.beforeEach(async ({ page }) => {
  await page.goto('/dokumente');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Dokumente', level: 1 })).toBeVisible();
});

async function suche(page: Page, frage: string) {
  await page.getByRole('searchbox').fill(frage);
  await page.getByRole('searchbox').press('Enter');
  await expect(page.getByRole('status').filter({ hasText: 'gefunden' })).toBeVisible();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('ein Dokument suchen, an der Fundstelle öffnen und herunterladen', async ({ page }) => {
  await suche(page, 'Gebührenbescheid');
  const treffer = page.getByRole('listitem').filter({ hasText: 'Bescheid.pdf' });
  await expect(treffer.locator('mark').first()).toHaveText('Gebührenbescheid');
  await passtInDieBreite(page);

  await treffer.getByRole('link', { name: 'Bescheid' }).click();
  await expect(page.getByRole('heading', { name: 'Bescheid', level: 1 })).toBeVisible();
  await expect(page.getByRole('img', { name: 'Seite 1' })).toBeVisible();
  await expect(page.locator('.wort').first()).toHaveText('Gebührenbescheid');
  await expect(page.locator('.wort').first()).toBeInViewport();
  await expect(page.getByText('Bescheid.pdf')).toBeVisible();
  await passtInDieBreite(page);

  const herunterladen = page.waitForEvent('download');
  await page.getByRole('link', { name: 'Herunterladen' }).click();
  const datei = await herunterladen;
  expect(datei.suggestedFilename()).toBe('Bescheid.pdf');
  expect(await readFile(await datei.path())).toEqual(
    await readFile('../backend/src/test/resources/dokumente/brief.pdf'),
  );

  await page.getByRole('link', { name: 'Zurück zur Liste' }).click();
  await expect(page.getByRole('searchbox')).toHaveValue('Gebührenbescheid');
});

test('auch auf einem Foto ist die Fundstelle markiert', async ({ page }) => {
  await suche(page, 'Rechnung');
  await page.getByRole('listitem').filter({ hasText: 'beleg.heic' }).getByRole('link').click();
  await expect(page.locator('.wort').filter({ hasText: 'Rechnung' })).toBeInViewport();
});

test('Text lässt sich aus dem Bild kopieren', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await suche(page, 'Gebührenbescheid');
  await page.getByRole('listitem').filter({ hasText: 'Bescheid.pdf' }).getByRole('link').click();
  await expect(page.locator('.wort').first()).toBeVisible();
  await page.evaluate(() => {
    const woerter = [...document.querySelectorAll('.schicht span')];
    const erstes = woerter.findIndex((wort) => wort.textContent === 'Gebührenbescheid');
    const auswahl = getSelection()!;
    auswahl.setBaseAndExtent(woerter[erstes], 0, woerter[erstes + 2], 1);
  });
  await page.keyboard.press('Control+c');
  const kopiert = () => page.evaluate(() => navigator.clipboard.readText());
  await expect.poll(kopiert).toBe('Gebührenbescheid für Grundstück');

  await page.getByRole('button', { name: 'Kopieren' }).click();
  await expect(page.getByText('Der Text der Seite ist kopiert.')).toBeVisible();
  expect((await kopiert()).length).toBeGreaterThan(40);
});

test('ein Dokument ohne Zugriff ist nicht zu finden', async ({ page }) => {
  await page.goto(`/dokumente/${process.env['WUEHLMAUS_VERBORGEN'] ?? 999999}`);
  await expect(page.getByRole('heading', { name: 'Dokument nicht gefunden' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Herunterladen' })).toHaveCount(0);
});
