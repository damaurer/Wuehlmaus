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
  await expect(page.locator('.spalten').getByText('Bescheid.pdf')).toBeVisible();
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

test('eine beschädigte Datei steht nur beim Stand des Einlesens, bis jemand sie ergänzt', async ({
  page,
}, angaben) => {
  // Jede Breite hat ihre eigene Datei, denn danach steht sie nicht mehr in der Liste.
  const name = `kaputt-${angaben.project.name}`;
  const titel = `Alter Vertrag ${angaben.project.name}`;
  await page.getByRole('button', { name: 'Alle', exact: true }).click();
  await expect(page.getByRole('link', { name: 'Bescheid', exact: true })).toBeVisible();
  await expect(page.getByText(name)).toHaveCount(0);
  await suche(page, name);
  await expect(page.getByText(name)).toHaveCount(0);

  await page.getByRole('link', { name: 'Stand des Einlesens' }).click();
  await expect(page.getByRole('heading', { name: 'Stand des Einlesens', level: 1 })).toBeVisible();
  const eintrag = page.getByRole('listitem').filter({ hasText: `${name}.pdf` });
  await expect(eintrag).toContainText('beschädigt');
  await passtInDieBreite(page);

  await eintrag.getByRole('button', { name: 'Titel und Kategorie' }).click();
  await eintrag.getByRole('textbox', { name: 'Titel' }).fill(titel);
  const kategorie = eintrag.getByRole('combobox', { name: 'Kategorie' });
  await kategorie.fill('Wohnungen');
  await eintrag.getByRole('button', { name: 'Speichern' }).click();
  await expect(eintrag.getByRole('alert')).toContainText('Meinst du „Wohnen“?');
  await expect(eintrag.getByRole('button', { name: 'Neue Kategorie anlegen' })).toBeVisible();
  await passtInDieBreite(page);
  await kategorie.fill('Wohnen');
  await passtInDieBreite(page);
  await eintrag.getByRole('button', { name: 'Speichern' }).click();
  await expect(page.getByText(`„${titel}“ steht jetzt bei den Dokumenten.`)).toBeVisible();
  await expect(eintrag).toHaveCount(0);

  await page.getByRole('link', { name: 'Zu den Dokumenten' }).click();
  await page.getByRole('link', { name: titel }).click();
  await expect(page.getByRole('heading', { name: titel, level: 1 })).toBeVisible();
  await expect(page.getByText('Wohnen')).toBeVisible();
});

test('eine Datei aus dem Eingang lässt sich zurücklegen', async ({ page }, { project }) => {
  await suche(page, 'Laubbläser');
  const treffer = page.getByRole('listitem').filter({ hasText: `Breite ${project.name}` });
  await treffer.getByRole('link').first().click();
  const umzuege = page.locator('app-umzuege li');
  await expect(umzuege.last()).toContainText(`Von Eingang/Scan ${project.name}.txt`);
  const vorher = await umzuege.count();
  const knopf = umzuege.first().getByRole('button', { name: 'Zurücklegen nach' });
  const dorthin = (await knopf.getAttribute('aria-label'))!.replace('Zurücklegen nach ', '');
  await passtInDieBreite(page);

  await knopf.press('Enter');
  await expect(page.getByRole('heading', { name: 'Umzüge der Datei' })).toBeFocused();
  // Ohne Neuladen steht sie wieder am alten Ort, unter dem alten Namen.
  await expect(umzuege).toHaveCount(vorher + 1);
  await expect(umzuege.first()).toContainText(`Nach ${dorthin}`);
  await expect(umzuege.first()).toContainText('zurückgelegt von');
  await expect(knopf).toBeVisible({ timeout: 30_000 });
  await expect(page.locator('.angaben .pfad').filter({ hasText: dorthin })).toBeVisible();
});

test('eine geschützte Datei lässt sich erneut lesen, die Zähler laufen mit', async ({ page }) => {
  await page.goto('/dokumente/einlesen');
  const eintrag = page.getByRole('listitem').filter({ hasText: 'geschuetzt.pdf' });
  await expect(eintrag).toContainText('Passwort');
  await eintrag.getByRole('button', { name: 'geschuetzt erneut versuchen' }).click();
  await expect(page.getByText('wird noch einmal gelesen')).toBeVisible();
  // Das Passwort fehlt weiterhin. Ohne Neuladen steht die Datei wieder da, und nichts wartet mehr.
  await expect(eintrag).toContainText('Passwort', { timeout: 30_000 });
  await expect(page.locator('dl div').filter({ hasText: 'Wartend' })).toContainText('0', {
    timeout: 30_000,
  });
});

test('ein Dokument ohne Zugriff ist nicht zu finden', async ({ page }) => {
  await page.goto(`/dokumente/${process.env['WUEHLMAUS_VERBORGEN'] ?? 999999}`);
  await expect(page.getByRole('heading', { name: 'Dokument nicht gefunden' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Herunterladen' })).toHaveCount(0);
});
