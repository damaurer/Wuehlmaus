import { type Page, expect, test } from '@playwright/test';
import { readFile } from 'node:fs/promises';

const PASSWORT = 'nur-fuer-die-pruefung';

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Zu kündigen ist drei Monate vor Ende des nächsten Jahres. Das findet die App ohne LLM. */
function vertrag(nummer: string, jahr: number) {
  return `Netz Beispiel GmbH
Vertrag über einen Internetanschluss

Vertragsnummer: ${nummer}
Vertragsbeginn: 01.01.${jahr}
Der Vertrag hat eine Mindestlaufzeit von 24 Monaten.
Er verlängert sich danach um jeweils 12 Monate, wenn er nicht mit einer Frist von 3 Monaten zum Ende der
Laufzeit gekündigt wird.
Der monatliche Preis beträgt 39,95 EUR.
Die Kündigung bedarf der Schriftform.
`;
}

test('aus einem Vertrag entsteht eine Kündigung zum Prüfen, Speichern und Ablegen', async ({
  page,
}, { project }) => {
  test.setTimeout(120_000);
  const zeichen = `K${project.name[0]}${Date.now()}`;
  const jahr = new Date().getFullYear();
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('input[multiple]').setInputFiles([
    {
      name: `Anschluss ${zeichen}.txt`,
      mimeType: 'text/plain',
      buffer: Buffer.from(vertrag(`N-${zeichen}`, jahr)),
    },
  ]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '1 neues Dokument.',
    { timeout: 30_000 },
  );

  const eintrag = page.locator('main li').filter({ hasText: zeichen });
  // Gelesen wird im Hintergrund.
  await expect(async () => {
    await page.goto('/ueberblick/vertraege');
    await expect(eintrag).toContainText('Kündigen bis', { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await eintrag.getByRole('link').click();
  await page.getByRole('link', { name: 'Kündigung vorbereiten' }).click();
  await expect(page).toHaveURL(/\/dokumente\/\d+\/schreiben\/kuendigung$/);
  const nummer = /\/dokumente\/(\d+)/.exec(page.url())![1];

  const feld = (name: string) =>
    page.locator('app-brieffeld').filter({ has: page.getByText(name, { exact: true }) });
  await expect(feld('Vertragsnummer').locator('.wert')).toHaveText(`N-${zeichen}`);
  await expect(feld('Vertragsnummer').getByRole('link')).toHaveAttribute(
    'href',
    new RegExp(`^/dokumente/${nummer}\\?seite=1&stelle=\\d+-\\d+$`),
  );
  await expect(feld('Vertragsende').locator('.wert')).toHaveText(`31.12.${jahr + 1}`);
  await expect(page.locator('blockquote')).toHaveText('Die Kündigung bedarf der Schriftform.');

  // Ohne LLM steht nicht fest, von wem der Vertrag ist.
  await expect(feld('Empfänger')).toContainText('Fehlt noch');
  await expect(page.getByRole('link', { name: 'PDF speichern' })).toHaveCount(0);
  await passtInDieBreite(page);
  const entwurf = page.getByRole('img', { name: 'Entwurf, Seite 1' });
  const vorher = await entwurf.getAttribute('src');
  await feld('Empfänger').getByRole('button', { name: 'Empfänger ändern' }).click();
  await page.getByLabel('Neuer Wert').fill('Netz Beispiel GmbH\nKabelweg 1\n12345 Musterstadt');
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Übernehmen' }).click();
  await expect(feld('Empfänger')).toContainText('Von dir eingetragen');
  await expect(entwurf).not.toHaveAttribute('src', vorher!);
  await expect
    .poll(() => entwurf.evaluate((bild: HTMLImageElement) => bild.complete && bild.naturalWidth))
    .toBeGreaterThan(100);

  const [kopie] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('link', { name: 'PDF speichern' }).click(),
  ]);
  expect(kopie.suggestedFilename()).toMatch(/^Kündigung .*\.pdf$/);
  expect((await readFile(await kopie.path())).subarray(0, 5).toString()).toBe('%PDF-');

  // Eine E-Mail entsteht erst als Vorschau, hier geht nichts hinaus.
  await page.getByRole('link', { name: 'E-Mail vorbereiten' }).click();
  await expect(page.locator('input[name=betreff]')).toHaveValue(/^Kündigung/);
  await expect(page.getByText('Verlangt ist anscheinend ein Brief')).toBeVisible();
  await passtInDieBreite(page);
  await page.getByRole('link', { name: 'Zum Schreiben' }).click();

  await page.getByRole('button', { name: 'Zum Dokument legen' }).click();
  await expect(page.getByText('Das Schreiben liegt jetzt beim Dokument.')).toBeFocused();
  await expect(page.locator('app-fassungsliste li')).toHaveCount(1);
  await passtInDieBreite(page);

  await page.goto('/assistent');
  await page.locator('textarea').fill(`Kündige den Vertrag in Dokument ${nummer}`);
  await page.locator('main form button').last().click();
  await page.getByRole('link', { name: 'Schreiben ansehen' }).last().click();
  await expect(page).toHaveURL(`/dokumente/${nummer}/schreiben/kuendigung`);

  // Nichts davon soll in den Listen anderer Tests stehen.
  await page.goto(`/dokumente/${nummer}`);
  const abschnitt = page.locator('app-schreiben-abschnitt');
  await expect(abschnitt.getByRole('link', { name: 'Kündigung vorbereiten' })).toBeVisible();
  await passtInDieBreite(page);
  await abschnitt.getByRole('button', { name: 'Fassung löschen' }).click();
  await abschnitt.getByRole('button', { name: 'Fassung löschen' }).click();
  await expect(abschnitt.locator('app-fassungsliste li')).toHaveCount(0);
  await page.getByRole('button', { name: 'Zuordnung ändern' }).click();
  await page.locator('app-vertrag-abschnitt select').selectOption('KEINER');
  await page.locator('app-vertrag-abschnitt button[type=submit]').click();
  await expect(page.locator('app-vertrag-abschnitt')).toContainText('Gehört zu keinem Vertrag.');
});
