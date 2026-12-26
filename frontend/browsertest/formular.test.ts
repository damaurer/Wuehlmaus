import { type Page, expect, test } from '@playwright/test';
import { type Server, createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import type { AddressInfo } from 'node:net';

/** Unter diesem Namen erreicht das Backend dieses Gerät. Läuft es ohne Docker, ist es `localhost`. */
const GERAET = process.env['WUEHLMAUS_GERAET'] ?? 'host.docker.internal';

const FELDER = ['Name:', 'Anschrift:', 'IBAN:', 'Bemerkung:', 'Name des Kindes:'];

/** Ein erfundenes Formular mit Feldern, je Zeile eines. Die Kennung macht es zu einer neuen Datei. */
function formular(kennung: string) {
  const zeilen = [`Antrag ${kennung}`, ...FELDER];
  const inhalt = zeilen
    .map((zeile, i) => `BT /F1 11 Tf 50 ${780 - 40 * i} Td (${zeile}) Tj ET`)
    .join('\n');
  const nummern = FELDER.map((_, i) => `${6 + i} 0 R`).join(' ');
  const teile = [
    `<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [${nummern}] /DA (/F1 11 Tf 0 g) /DR << /Font << /F1 5 0 R >> >> >> >>`,
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> /Annots [${nummern}] >>`,
    `<< /Length ${inhalt.length} >>\nstream\n${inhalt}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>',
    ...FELDER.map((_, i) => {
      const unten = 735 - 40 * i;
      return `<< /Type /Annot /Subtype /Widget /FT /Tx /F 4 /T (Text${i}) /P 3 0 R /Rect [170 ${unten} 500 ${unten + 20}] >>`;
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

test('ein Formular ist mit den eigenen Angaben ausgefüllt und lässt sich speichern', async ({
  page,
}, { project }) => {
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
    await expect(abschnitt).toContainText('Eingetragen', { timeout: 2_000 });
  }).toPass({ timeout: 80_000 });
  await expect(abschnitt).toContainText('1 Feld ist mit deinen Angaben ausgefüllt.');
  await expect(abschnitt.locator('.wert')).toHaveText('Musterstraße 5, 12345 Musterstadt');
  await expect(abschnitt.getByRole('link', { name: 'Aus „Meine Angaben“' })).toBeVisible();
  await abschnitt.getByText('Das füllst du selbst aus (4)').click();
  await expect(abschnitt.locator('details li').filter({ hasText: 'IBAN' })).toContainText(
    'Diese Angabe kennt die Wühlmaus nicht von dir.',
  );
  await expect(abschnitt.locator('details li').filter({ hasText: 'Kindes' })).toContainText(
    'nicht sicher',
  );
  await passtInDieBreite(page);

  const [kopie] = await Promise.all([
    page.waitForEvent('download'),
    abschnitt.getByRole('link', { name: 'Ausgefüllt speichern' }).click(),
  ]);
  expect(kopie.suggestedFilename()).toMatch(/ ausgefüllt\.pdf$/);
  const inhalt = await readFile(await kopie.path());
  expect(inhalt.subarray(0, 5).toString()).toBe('%PDF-');
  expect(inhalt.equals(original)).toBe(false);
  const nummer = /\/dokumente\/(\d+)/.exec(page.url())![1];
  const danach = await page.request.get(`/api/dokumente/${nummer}/datei`);
  expect((await danach.body()).equals(original)).toBe(true);

  await page.goto('/assistent');
  await page.locator('textarea').fill(`Fülle Dokument ${nummer} aus`);
  await page.locator('main form button').last().click();
  await expect(page.locator('ol p.text').last()).toContainText(
    '1 Feld habe ich mit deinen Angaben ausgefüllt.',
  );
  await passtInDieBreite(page);
});
