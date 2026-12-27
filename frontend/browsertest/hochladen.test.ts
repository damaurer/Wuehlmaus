import { randomBytes } from 'node:crypto';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { type Page, expect, test } from '@playwright/test';

/**
 * Ein eigenes Konto und Dateien ohne lesbaren Text: Sie werden nie eingeordnet und bleiben deshalb bei dieser
 * Person, sonst kämen sie den übrigen Tests in die Quere.
 */
const PASSWORT = 'nur-fuer-die-pruefung';
const VORLAEUFIG = 'vorlaeufig-fuer-die-pruefung';
const MB = 1 << 20;

const datei = (name: string, groesse = 2_000) => ({
  name,
  mimeType: 'application/octet-stream',
  buffer: randomBytes(groesse),
});

async function meldeAn(page: Page, anmeldename: string, passwort: string) {
  await page.getByLabel('Anmeldename').fill(anmeldename);
  await page.getByRole('textbox', { name: 'Passwort' }).fill(passwort);
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test.beforeEach(async ({ page }, { project }) => {
  const person = `laedt-${project.name.toLowerCase()}-${Date.now()}`;
  await page.goto('/einstellungen');
  await meldeAn(page, 'pruefung', PASSWORT);
  const personen = page.locator('app-personen');
  await personen.getByRole('button', { name: 'Person anlegen' }).click();
  await personen.getByLabel('Name', { exact: true }).fill(person);
  await personen.getByLabel('Anmeldename').fill(person);
  await personen.locator('input[name=passwort]').fill(VORLAEUFIG);
  await personen.getByRole('button', { name: 'Konto anlegen' }).click();
  await expect(personen.getByText(`${person} kann sich jetzt anmelden`)).toBeVisible();

  await page.context().clearCookies();
  await page.goto('/eingang');
  await meldeAn(page, person, VORLAEUFIG);
  await page.locator('input[name=bisher]').fill(VORLAEUFIG);
  await page.locator('input[name=neu]').fill(PASSWORT);
  await page.locator('button[type=submit]').first().click();
  await expect(page.getByRole('heading', { name: 'Eingang', level: 1 })).toBeVisible();
});

test('Dateien und Ordner kommen an, auch große, und Doppelte nur einmal', async ({ page }) => {
  const stand = page.getByRole('group', { name: 'Dateien hochladen' });
  const doppelt = datei('Kopie.dat');
  const auswahl = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: 'Dateien hochladen' }).click();
  await (
    await auswahl
  ).setFiles([
    datei('Groß.dat', 9 * MB),
    doppelt,
    { ...doppelt, name: 'Kopie (1).dat' },
    { ...datei('Leer.dat'), buffer: Buffer.alloc(0) },
  ]);
  await expect(stand).toContainText('2 neue Dokumente.', { timeout: 30_000 });
  await expect(stand).toContainText('1 Datei gab es schon.');
  await expect(stand).toContainText('1 Datei kam nicht an');
  await expect(stand).toContainText('Die Datei ist leer.');
  await expect(stand.getByRole('listitem')).toHaveText('Leer.dat');
  await passtInDieBreite(page);

  // Nicht neben den Quelltexten, sonst lädt `npm start` die Seite neu.
  const ordner = mkdtempSync(join(tmpdir(), 'hochladen-'));
  mkdirSync(join(ordner, 'Garten'), { recursive: true });
  writeFileSync(join(ordner, 'Eins.dat'), randomBytes(2_000));
  writeFileSync(join(ordner, 'Garten', 'Zwei.dat'), randomBytes(2_000));
  writeFileSync(join(ordner, 'Garten', 'Thumbs.db'), 'Vorschau');
  await page.locator('input[webkitdirectory]').setInputFiles(ordner);
  await expect(stand).toContainText('1 Hilfsdatei des Betriebssystems ist ausgelassen.');
  await expect(stand).toContainText('2 neue Dokumente.');
  await expect(stand).not.toContainText('nicht an');

  await stand.getByRole('button', { name: 'Hinweis schließen' }).click();
  await expect(stand).toHaveText('');
  // Ohne lesbaren Text stehen sie dort und nicht unter „Dokumente“.
  await page.goto('/dokumente/einlesen');
  await expect(page.locator('main')).toContainText('Groß');
  await expect(page.locator('main')).toContainText('Zwei');
});

test('nach einem Abriss geht es von selbst weiter, und Abbrechen hält an', async ({ page }) => {
  const stand = page.getByRole('group', { name: 'Dateien hochladen' });
  const stellen: string[] = [];
  let abriss = true;
  await page.route('**/api/hochladungen/*/inhalt?*', async (route) => {
    const stelle = new URL(route.request().url()).searchParams.get('ab')!;
    if (stelle !== '0' && abriss) {
      abriss = false;
      await route.abort('connectionreset');
    } else {
      stellen.push(stelle);
      await route.continue();
    }
  });
  await page.locator('input[multiple]').setInputFiles(datei('Abriss.dat', 9 * MB));
  // Weiter geht es auch, während die Person etwas anderes ansieht.
  await page.getByRole('link', { name: 'Assistent' }).click();
  await expect(stand).toContainText('1 neues Dokument.', { timeout: 30_000 });
  expect(stellen).toEqual(['0', `${4 * MB}`, `${8 * MB}`]);

  await page.unroute('**/api/hochladungen/*/inhalt?*');
  await page.route('**/api/hochladungen/*/inhalt?*', () => undefined); // Antwortet nie
  await page.locator('input[multiple]').setInputFiles(datei('Abbruch.dat', 5 * MB));
  await expect(stand).toContainText('0 von 1 Datei übertragen');
  await passtInDieBreite(page);
  await stand.getByRole('button', { name: 'Hochladen abbrechen' }).click();
  await expect(stand).toContainText('Abgebrochen.');
  await expect(stand).toBeFocused();
  await expect(stand.getByRole('button', { name: 'Hinweis schließen' })).toBeVisible();
  await expect(stand).not.toContainText('neue');
});

test('Dateien lassen sich in den Chat ziehen', async ({ page }) => {
  await page.goto('/assistent');
  const ziehe = (art: string) =>
    page.getByRole('textbox').evaluate((ziel, art) => {
      const gezogen = new DataTransfer();
      gezogen.items.add(new File([crypto.getRandomValues(new Uint8Array(500))], 'Gezogen.dat'));
      ziel.dispatchEvent(
        new DragEvent(art, { dataTransfer: gezogen, bubbles: true, cancelable: true }),
      );
    }, art);
  await expect(page.getByRole('textbox')).toBeVisible();
  await ziehe('dragover');
  await expect(page.getByText('Loslassen zum Hochladen')).toBeVisible();
  await ziehe('drop');
  await expect(page.getByText('Loslassen zum Hochladen')).toHaveCount(0);
  const stand = page.getByRole('group', { name: 'Dateien hochladen' });
  await expect(stand).toContainText('1 neues Dokument.', { timeout: 30_000 });
  await expect(stand).toContainText('Bis dahin siehst nur du es.');
  await passtInDieBreite(page);
  await stand.getByRole('link', { name: 'Stand des Einlesens' }).click();
  await expect(page.getByRole('heading', { name: 'Stand des Einlesens', level: 1 })).toBeVisible();
});
