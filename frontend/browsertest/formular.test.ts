import { type Page, expect, test } from '@playwright/test';
import { type Server, createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import type { AddressInfo } from 'node:net';

/** Unter diesem Namen erreicht das Backend dieses Gerät. Läuft es ohne Docker, ist es `localhost`. */
const GERAET = process.env['WUEHLMAUS_GERAET'] ?? 'host.docker.internal';

const FELDER = ['Name:', 'Anschrift:', 'IBAN:', 'Bemerkung:', 'Name des Kindes:'];
const TEXTFELD = '/FT /Tx';
/** Danach kommen ein Kästchen und eine Liste. */
const WEITERE = [
  { beschriftung: 'Ich beziehe Leistungen:', art: '/FT /Btn' },
  { beschriftung: 'Familienstand:', art: '/FT /Ch /Ff 131072 /Opt [(ledig) (verheiratet)]' },
];
const ALLE = [...FELDER.map((beschriftung) => ({ beschriftung, art: TEXTFELD })), ...WEITERE];

/** Ein erfundenes Formular mit Feldern, je Zeile eines. Die Kennung macht es zu einer neuen Datei. */
function formular(kennung: string) {
  const zeilen = [`Antrag ${kennung}`, ...ALLE.map(({ beschriftung }) => beschriftung)];
  const inhalt = zeilen
    .map((zeile, i) => `BT /F1 11 Tf 50 ${780 - 40 * i} Td (${zeile}) Tj ET`)
    .join('\n');
  const nummern = ALLE.map((_, i) => `${6 + i} 0 R`).join(' ');
  const teile = [
    `<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [${nummern}] /DA (/F1 11 Tf 0 g) /DR << /Font << /F1 5 0 R >> >> >> >>`,
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> /Annots [${nummern}] >>`,
    `<< /Length ${inhalt.length} >>\nstream\n${inhalt}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>',
    ...ALLE.map(({ art }, i) => {
      const unten = 735 - 40 * i;
      const rechts = art.includes('Btn') ? 200 : 500;
      return `<< /Type /Annot /Subtype /Widget ${art} /F 4 /T (Text${i}) /P 3 0 R /Rect [${rechts - (rechts > 200 ? 330 : 16)} ${unten} ${rechts} ${unten + 16}] >>`;
    }),
  ];
  let pdf = '%PDF-1.7\n';
  const stellen = teile.map((teil, i) => {
    const stelle = pdf.length;
    pdf += `${i + 1} 0 obj\n${teil}\nendobj\n`;
    return `${`${stelle}`.padStart(10, '0')} 00000 n \n`;
  });
  const verzeichnis = pdf.length;
  pdf += `xref\n0 ${teile.length + 1}\n0000000000 65535 f \n${stellen.join('')}`;
  pdf += `trailer\n<< /Size ${teile.length + 1} /Root 1 0 R >>\nstartxref\n${verzeichnis}\n%%EOF\n`;
  return Buffer.from(pdf, 'latin1');
}

/** Ein LLM, das nur Formulare versteht: Außer beim Kind geht es immer um die Person selbst. */
let llm: Server;

test.beforeAll(async () => {
  llm = createServer((anfrage, antwort) => {
    let inhalt = '';
    anfrage.on('data', (teil) => (inhalt += teil));
    anfrage.on('end', () => {
      antwort.setHeader('Content-Type', 'application/json');
      if (anfrage.url === '/v1/models') {
        antwort.end(
          '{"object":"list","data":[{"id":"probe","object":"model","created":0,"owned_by":"x"}]}',
        );
        return;
      }
      const schema = JSON.stringify(JSON.parse(inhalt).response_format) ?? '';
      const felder = [...schema.matchAll(/"(Feld \d+: [^"\\]+)":/g)].map(([, feld]) => [
        feld,
        feld!.includes('Kind') ? 'jemand anderes' : 'Person selbst',
      ]);
      const content = felder.length ? JSON.stringify(Object.fromEntries(felder)) : 'Bereit.';
      antwort.end(
        JSON.stringify({
          id: '1',
          object: 'chat.completion',
          created: 0,
          model: 'probe',
          choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
        }),
      );
    });
  });
  await new Promise<void>((weiter) => llm.listen(0, '0.0.0.0', weiter));
});

test.afterAll(() => {
  llm.closeAllConnections();
  llm.close();
});

async function aendere(page: Page, method: string, adresse: string, data?: object) {
  const cookies = await page.context().cookies();
  const wert = cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '';
  const antwort = await page.request.fetch(adresse, {
    method,
    data,
    headers: { 'X-XSRF-TOKEN': wert },
  });
  expect(antwort.status()).toBe(204);
}

const stelleLlmEin = (page: Page, port: number) =>
  aendere(page, 'PUT', '/api/llm', {
    adresse: `http://${GERAET}:${port}`,
    modell: 'probe',
    ausserhalbBestaetigt: false,
  });

/** Andere Tests fangen ohne eigene Anschrift an. */
async function raeumeAnschriftenWeg(page: Page) {
  const { angaben } = await (await page.request.get('/api/stammdaten')).json();
  for (const { art, aktuell, kuenftige, fruehere } of angaben) {
    if (art === 'ANSCHRIFT') {
      for (const { id } of [aktuell, ...kuenftige, ...fruehere].filter(Boolean)) {
        await aendere(page, 'DELETE', `/api/stammdaten/${id}`);
      }
    }
  }
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test.beforeEach(async ({ page }) => {
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.locator('input[multiple]')).toBeAttached();
  await stelleLlmEin(page, (llm.address() as AddressInfo).port);
  await raeumeAnschriftenWeg(page);
});

test.afterEach(async ({ page }) => {
  await raeumeAnschriftenWeg(page);
  // Hier antwortet nichts. Ganz ohne LLM ordnete das Ersatzmodell neue Dokumente der übrigen Tests gleich ein.
  await stelleLlmEin(page, 1);
});

test('ein Formular lässt sich prüfen, ändern, fertigstellen und ablegen', async ({ page }, {
  project,
}) => {
  test.setTimeout(120_000);
  const kennung = `${project.name}${Date.now()}`;
  const original = formular(kennung);
  await page
    .locator('input[multiple]')
    .setInputFiles([
      { name: `Antrag ${kennung}.pdf`, mimeType: 'application/pdf', buffer: original },
    ]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '1 neues Dokument.',
    { timeout: 30_000 },
  );
  await aendere(page, 'POST', '/api/stammdaten', {
    art: 'ANSCHRIFT',
    wert: 'Musterstraße 5, 12345 Musterstadt',
  });

  const abschnitt = page.locator('app-formular-abschnitt');
  // Gelesen und zugeordnet wird im Hintergrund.
  await expect(async () => {
    await page.goto(`/dokumente?wer=alle&frage=${kennung}`);
    await page.locator('main li h2 a').first().click({ timeout: 2_000 });
    await expect(abschnitt).toContainText('Prüfen und fertigstellen', { timeout: 2_000 });
  }).toPass({ timeout: 80_000 });
  await expect(abschnitt).toContainText('1 Feld ist mit deinen Angaben ausgefüllt.');
  const nummer = /\/dokumente\/(\d+)/.exec(page.url())![1];
  await abschnitt.getByRole('link', { name: 'Prüfen und fertigstellen' }).click();
  await expect(page).toHaveURL(`/dokumente/${nummer}/formular`);

  const feld = (name: string) =>
    page.locator('app-formular-feld').filter({ has: page.getByText(name, { exact: true }) });
  await expect(feld('Anschrift').locator('.wert')).toHaveText('Musterstraße 5, 12345 Musterstadt');
  await expect(feld('Anschrift').getByRole('link', { name: 'Aus „Meine Angaben“' })).toBeVisible();
  await expect(feld('IBAN')).toContainText('Diese Angabe kennt die Wühlmaus nicht von dir.');
  await expect(feld('Name des Kindes')).toContainText('nicht sicher');
  await passtInDieBreite(page);

  // Am PC nebeneinander, am Handy zum Umschalten.
  const bilder = page.locator('app-formular-seitenbild img');
  if (project.name === 'PC') {
    await expect(bilder).toHaveCount(2);
  } else {
    await expect(bilder).toHaveAccessibleName('Ausgefüllt, Seite 1');
    await page.getByRole('button', { name: 'Original', exact: true }).click();
    await expect(bilder).toHaveAccessibleName('Original, Seite 1');
    await page.getByRole('button', { name: 'Ausgefüllt', exact: true }).click();
  }
  const entwurf = page.getByRole('img', { name: 'Ausgefüllt, Seite 1' });
  const geladen = () =>
    expect
      .poll(() => entwurf.evaluate((bild: HTMLImageElement) => bild.complete && bild.naturalWidth))
      .toBeGreaterThan(100);
  await geladen();
  const vorher = await entwurf.getAttribute('src');

  await feld('Name des Kindes').getByRole('button', { name: 'ändern' }).click();
  await page.getByLabel('Neuer Wert').fill('Mia Muster');
  await page.getByRole('button', { name: 'Übernehmen' }).click();
  await expect(feld('Name des Kindes')).toContainText('Von dir geändert');
  await expect(entwurf).not.toHaveAttribute('src', vorher!);
  await geladen();
  await feld('Ich beziehe Leistungen').getByRole('checkbox').check();
  await expect(feld('Ich beziehe Leistungen')).toContainText('Von dir geändert');
  await feld('Familienstand').getByRole('combobox').selectOption('verheiratet');
  await expect(feld('Familienstand')).toContainText('Von dir geändert');
  await feld('Name des Kindes').getByRole('button', { name: 'auf der Seite zeigen' }).click();
  await expect(page.locator('app-formular-seitenbild .marke').first()).toBeInViewport();

  // Was geändert ist, bleibt es auch nach dem Neuladen.
  await page.goto(`/dokumente/${nummer}/formular`);
  await expect(feld('Name des Kindes').locator('.wert')).toHaveText('Mia Muster');
  await passtInDieBreite(page);
  const [kopie] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('link', { name: 'Ausgefüllt speichern' }).click(),
  ]);
  expect(kopie.suggestedFilename()).toMatch(/ ausgefüllt\.pdf$/);
  const inhalt = await readFile(await kopie.path());
  expect(inhalt.subarray(0, 5).toString()).toBe('%PDF-');
  expect(inhalt.equals(original)).toBe(false);

  await page.goto('/assistent');
  await page.locator('textarea').fill(`Fülle Dokument ${nummer} aus`);
  await page.locator('main form button').last().click();
  await expect(page.locator('ol p.text').last()).toContainText('4 Felder habe ich');
  await page
    .locator('textarea')
    .fill(`Trag die IBAN DE02120300000000202051 in Dokument ${nummer} ein`);
  await page.locator('main form button').last().click();
  await page.getByRole('button', { name: 'Ausführen' }).last().click();
  await expect(page.getByRole('button', { name: 'Rückgängig' }).last()).toBeVisible();
  await passtInDieBreite(page);

  await page.goto('/ueberblick/formulare');
  await page.getByRole('link', { name: `Antrag ${kennung}` }).click();
  await expect(feld('IBAN').locator('.wert')).toHaveText('DE02 1203 0000 0000 2020 51');
  await page.getByRole('button', { name: 'Ablegen und als erledigt markieren' }).click();
  await expect(page.getByText('Das Formular ist erledigt. Die ausgefüllte')).toBeFocused();
  await expect(page.locator('app-fassungsliste li')).toHaveCount(1);
  await passtInDieBreite(page);
  const [fassung] = await Promise.all([
    page.waitForEvent('download'),
    page.locator('app-fassungsliste a').click(),
  ]);
  expect((await readFile(await fassung.path())).subarray(0, 5).toString()).toBe('%PDF-');
  const danach = await page.request.get(`/api/dokumente/${nummer}/datei`);
  expect((await danach.body()).equals(original)).toBe(true);

  await page.getByRole('link', { name: 'Zum Dokument' }).click();
  await expect(abschnitt).toContainText('Erledigt von');
  await expect(page.getByText('Ausgefüllte Fassung', { exact: true })).toBeVisible();
  await passtInDieBreite(page);
});
