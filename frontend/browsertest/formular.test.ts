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
const UNTERSCHRIFT = { beschriftung: 'Unterschrift:', art: '/FT /Sig' };
const ALLE = [...FELDER.map((beschriftung) => ({ beschriftung, art: TEXTFELD })), ...WEITERE];

/** Ein erfundenes Formular mit Feldern, je Zeile eines. Die Kennung macht es zu einer neuen Datei. */
function formular(kennung: string, felder = ALLE) {
  const zeilen = [`Antrag ${kennung}`, ...felder.map(({ beschriftung }) => beschriftung)];
  const inhalt = zeilen
    .map((zeile, i) => `BT /F1 11 Tf 50 ${780 - 40 * i} Td (${zeile}) Tj ET`)
    .join('\n');
  return pdf(
    inhalt,
    felder.map(({ art }, i) => {
      const unten = 735 - 40 * i;
      const rechts = art.includes('Btn') ? 200 : 500;
      return `<< /Type /Annot /Subtype /Widget ${art} /F 4 /T (Text${i}) /P 3 0 R /Rect [${rechts - (rechts > 200 ? 330 : 16)} ${unten} ${rechts} ${unten + 16}] >>`;
    }),
  );
}

/** Zum Ausdrucken: Die Datei kennt keine Felder. Mit Linien sieht die App selbst, wo etwas hingehört. */
function papier(kennung: string, mitLinien: boolean) {
  const zeilen = [
    `Antrag ${kennung}`,
    'Bitte vollst\\344ndig ausf\\374llen.',
    'Name:',
    'Anschrift:',
    'IBAN:',
    'Telefon:',
  ];
  const text = zeilen.map((zeile, i) => `BT /F1 11 Tf 50 ${780 - 40 * i} Td (${zeile}) Tj ET`);
  const linien = zeilen.slice(2).map((_, i) => `150 ${698 - 40 * i} m 500 ${698 - 40 * i} l S`);
  return pdf([...text, ...(mitLinien ? linien : [])].join('\n'), []);
}

/** @param felder die Beschreibung jedes Felds. Ohne ist es ein gewöhnliches PDF */
function pdf(inhalt: string, felder: string[]) {
  const nummern = felder.map((_, i) => `${6 + i} 0 R`).join(' ');
  const formular = `/AcroForm << /Fields [${nummern}] /DA (/F1 11 Tf 0 g) /DR << /Font << /F1 5 0 R >> >> >>`;
  const teile = [
    `<< /Type /Catalog /Pages 2 0 R ${felder.length ? formular : ''} >>`,
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> /Annots [${nummern}] >>`,
    `<< /Length ${inhalt.length} >>\nstream\n${inhalt}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>',
    ...felder,
  ];
  let datei = '%PDF-1.7\n';
  const stellen = teile.map((teil, i) => {
    const stelle = datei.length;
    datei += `${i + 1} 0 obj\n${teil}\nendobj\n`;
    return `${`${stelle}`.padStart(10, '0')} 00000 n \n`;
  });
  const verzeichnis = datei.length;
  datei += `xref\n0 ${teile.length + 1}\n0000000000 65535 f \n${stellen.join('')}`;
  datei += `trailer\n<< /Size ${teile.length + 1} /Root 1 0 R >>\nstartxref\n${verzeichnis}\n%%EOF\n`;
  return Buffer.from(datei, 'latin1');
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

async function ladeHoch(page: Page, kennung: string, buffer: Buffer) {
  await page
    .locator('input[multiple]')
    .setInputFiles([{ name: `Antrag ${kennung}.pdf`, mimeType: 'application/pdf', buffer }]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '1 neues Dokument.',
    { timeout: 30_000 },
  );
}

/** Wartet, bis das Formular bereit ist. Gelesen und zugeordnet wird im Hintergrund. */
async function oeffneDokument(page: Page, kennung: string) {
  await expect(async () => {
    await page.goto(`/dokumente?wer=alle&frage=${kennung}`);
    await page.locator('main li h2 a').first().click({ timeout: 2_000 });
    await expect(page.locator('app-formular-abschnitt')).toContainText('Prüfen und fertigstellen', {
      timeout: 2_000,
    });
  }).toPass({ timeout: 80_000 });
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
  await ladeHoch(page, kennung, original);
  await aendere(page, 'POST', '/api/stammdaten', {
    art: 'ANSCHRIFT',
    wert: 'Musterstraße 5, 12345 Musterstadt',
  });

  const abschnitt = page.locator('app-formular-abschnitt');
  await oeffneDokument(page, kennung);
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
    page.locator('app-fassungsliste a[download]').click(),
  ]);
  expect((await readFile(await fassung.path())).subarray(0, 5).toString()).toBe('%PDF-');
  const danach = await page.request.get(`/api/dokumente/${nummer}/datei`);
  expect((await danach.body()).equals(original)).toBe(true);

  await page.getByRole('link', { name: 'Zum Dokument' }).click();
  await expect(abschnitt).toContainText('Erledigt von');
  await expect(page.getByText('Ausgefüllte Fassung', { exact: true })).toBeVisible();
  await passtInDieBreite(page);
});

test('auf einem Formular ohne Felder lässt sich Text setzen und verschieben', async ({ page }, {
  project,
}) => {
  test.setTimeout(120_000);
  const kennung = `Papier${project.name}${Date.now()}`;
  await ladeHoch(page, kennung, papier(kennung, true));
  await aendere(page, 'POST', '/api/stammdaten', {
    art: 'ANSCHRIFT',
    wert: 'Musterstraße 5, 12345 Musterstadt',
  });
  await oeffneDokument(page, kennung);
  await page.getByRole('link', { name: 'Prüfen und fertigstellen' }).click();

  const feld = (name: string) =>
    page.locator('app-formular-feld').filter({ has: page.getByText(name, { exact: true }) });
  await expect(page.getByText('Dieses Formular ist ein Bild.')).toBeVisible();
  await expect(feld('Anschrift').locator('.wert')).toHaveText('Musterstraße 5, 12345 Musterstadt');
  await expect(page.locator('app-formular-feld')).toHaveCount(4);
  const entwurf = page.getByRole('img', { name: 'Ausgefüllt, Seite 1' });
  const geladen = () =>
    expect
      .poll(() => entwurf.evaluate((bild: HTMLImageElement) => bild.complete && bild.naturalWidth))
      .toBeGreaterThan(100);
  await geladen();
  let vorher = await entwurf.getAttribute('src');

  // Mit dem Finger oder der Maus ziehen, dann mit den Knöpfen genau ausrichten
  await feld('Anschrift').getByRole('button', { name: 'verschieben' }).click();
  await expect(page.getByText('Tippe auf die Stelle')).toBeInViewport();
  const rahmen = page.locator('.schiebbar .marke');
  await rahmen.scrollIntoViewIfNeeded();
  const davor = (await rahmen.boundingBox())!;
  await page.mouse.move(davor.x + 20, davor.y + 5);
  await page.mouse.down();
  await page.mouse.move(davor.x + 40, davor.y + 45, { steps: 4 });
  await page.mouse.up();
  await expect
    .poll(async () => Math.round((await rahmen.boundingBox())!.y - davor.y))
    .toBeGreaterThan(35);
  await page.getByRole('button', { name: 'Nach oben' }).click();
  await page.getByRole('button', { name: 'Schmaler' }).click();
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Hier hinsetzen' }).click();
  await expect(page.getByText('Anschrift ist verschoben.')).toBeVisible();
  await expect(entwurf).not.toHaveAttribute('src', vorher!);
  await geladen();
  await feld('Anschrift').getByRole('button', { name: 'zurück an den alten Platz' }).click();
  await expect(page.getByText('Anschrift liegt wieder am alten Platz.')).toBeVisible();
  await expect(entwurf).toHaveAttribute('src', vorher!);

  // Eigener Text, wohin man tippt
  await page.getByRole('button', { name: 'Text ergänzen' }).click();
  await page.getByLabel('Eigener Text').fill('Mitglied seit 2019');
  vorher = await entwurf.getAttribute('src');
  await entwurf.click({ position: { x: 60, y: 200 } });
  await page.getByRole('button', { name: 'Hier hinsetzen' }).click();
  await expect(feld('Eigener Text').locator('.wert')).toHaveText('Mitglied seit 2019');
  await expect(entwurf).not.toHaveAttribute('src', vorher!);
  await geladen();

  await page.getByRole('button', { name: 'Liste zum Abschreiben' }).click();
  await expect(page.getByRole('row', { name: /Anschrift/ })).toContainText('Musterstraße 5');
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Ablegen und als erledigt markieren' }).click();
  await expect(page.locator('app-fassungsliste li')).toHaveCount(1);
});

test('ohne erkennbare Linien steht gleich die Liste zum Abschreiben da', async ({ page }, {
  project,
}) => {
  test.setTimeout(120_000);
  const kennung = `Blass${project.name}${Date.now()}`;
  await ladeHoch(page, kennung, papier(kennung, false));
  await aendere(page, 'POST', '/api/stammdaten', {
    art: 'ANSCHRIFT',
    wert: 'Musterstraße 5, 12345 Musterstadt',
  });
  await oeffneDokument(page, kennung);
  await page.getByRole('link', { name: 'Prüfen und fertigstellen' }).click();
  await expect(page.getByText('Die Wühlmaus ist sich nicht sicher')).toBeVisible();
  await expect(page.getByRole('row', { name: /Anschrift/ })).toContainText('Musterstraße 5');
  await expect(page.locator('app-formular-feld')).toHaveCount(0);
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Auf dem Blatt ausfüllen' }).click();
  await expect(page.locator('app-formular-feld').first()).toContainText('noch nicht auf dem Blatt');
  await page.getByRole('button', { name: 'Anschrift auf das Blatt setzen' }).click();
  await page.getByRole('button', { name: 'Hier hinsetzen' }).click();
  await expect(page.getByText('Anschrift ist verschoben.')).toBeVisible();
});

test('eine hinterlegte Unterschrift lässt sich einsetzen, entfernen und ablegen', async ({ page }, {
  project,
}) => {
  test.setTimeout(120_000);
  await page.goto('/einstellungen/unterschrift');
  const speichern = page.getByRole('button', { name: 'Speichern' });
  const hinterlegte = page.getByRole('img', { name: 'Deine hinterlegte Unterschrift' });
  const breite = () =>
    hinterlegte.evaluate((bild: HTMLImageElement) => (bild.complete ? bild.naturalWidth : 0));

  await expect(speichern).toBeDisabled();
  const flaeche = page.getByRole('img', { name: 'Feld zum Unterschreiben' });
  await flaeche.scrollIntoViewIfNeeded();
  const { x, y, width, height } = (await flaeche.boundingBox())!;
  await page.mouse.move(x + width * 0.2, y + height * 0.6);
  await page.mouse.down();
  for (let i = 1; i <= 24; i++) {
    const hoehe = 0.6 + 0.2 * Math.sin(i * 1.3);
    await page.mouse.move(x + width * (0.2 + i * 0.025), y + height * hoehe);
  }
  await page.mouse.up();
  await passtInDieBreite(page);
  await speichern.click();
  await expect(page.getByText('Deine Unterschrift ist hinterlegt.')).toBeFocused();
  await expect.poll(breite).toBeGreaterThan(200);
  await passtInDieBreite(page);

  // Statt gezeichnet auch als Foto: dunkle Schrift auf grauem Papier
  const foto = await page.evaluate(() => {
    const blatt = document.createElement('canvas');
    [blatt.width, blatt.height] = [600, 300];
    const stift = blatt.getContext('2d')!;
    stift.fillStyle = '#d8d4cc';
    stift.fillRect(0, 0, 600, 300);
    stift.lineWidth = 5;
    stift.strokeStyle = '#1b2a6b';
    stift.beginPath();
    stift.moveTo(150, 180);
    stift.bezierCurveTo(230, 40, 260, 280, 450, 120);
    stift.stroke();
    return blatt.toDataURL('image/jpeg', 0.9).split(',')[1]!;
  });
  await page.getByRole('button', { name: 'Bild hochladen' }).click();
  await page
    .locator('main input[type=file]')
    .setInputFiles([
      { name: 'foto.jpg', mimeType: 'image/jpeg', buffer: Buffer.from(foto, 'base64') },
    ]);
  await expect(page.getByRole('img', { name: 'So sieht deine Unterschrift' })).toBeVisible();
  await passtInDieBreite(page);
  await speichern.click();
  await expect(page.getByText('Deine Unterschrift ist hinterlegt.')).toBeFocused();
  await expect.poll(breite).toBeGreaterThan(250);
  expect(await breite()).toBeLessThan(350);

  const kennung = `Unterschrift${project.name}${Date.now()}`;
  await page.goto('/eingang');
  const kopf = `${kennung} an amt@stadt.example`;
  await ladeHoch(page, kennung, formular(kopf, [...ALLE, UNTERSCHRIFT]));
  await oeffneDokument(page, kennung);
  await page.getByRole('link', { name: 'Prüfen und fertigstellen' }).click();
  const feld = page
    .locator('app-formular-feld')
    .filter({ has: page.getByText('Unterschrift', { exact: true }) });
  const entwurf = page.getByRole('img', { name: 'Ausgefüllt, Seite 1' });
  const einsetzen = feld.getByRole('button', { name: 'Meine Unterschrift einsetzen' });
  await expect(entwurf).toBeVisible();
  const leer = await entwurf.getAttribute('src');
  await einsetzen.click();
  await expect(feld).toContainText('Deine Unterschrift ist eingesetzt.');
  await expect(entwurf).not.toHaveAttribute('src', leer!);
  await passtInDieBreite(page);
  await feld.getByRole('button', { name: 'Unterschrift entfernen' }).click();
  await expect(feld).toContainText('Deine Unterschrift ist entfernt.');

  // Statt im Feld an einer selbst gewählten Stelle
  await page.getByRole('button', { name: 'Unterschrift setzen' }).click();
  await entwurf.click({ position: { x: 60, y: 200 } });
  await page.getByRole('button', { name: 'Unterschrift größer' }).click();
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Hier hinsetzen' }).click();
  await expect(page.getByText('Deine Unterschrift ist eingesetzt.').first()).toBeVisible();

  // Wohin es geht, entscheidet die Person. Vor einer Adresse, die nur im Formular steht, warnt die App.
  await page.getByRole('link', { name: 'E-Mail vorbereiten' }).click();
  await expect(page.getByText('Steht im Formular auf Seite 1.')).toBeVisible();
  await expect(page.getByText('Ob amt@stadt.example')).toBeVisible();
  await expect(page.getByLabel('An', { exact: true })).toHaveValue('');
  await page.getByRole('button', { name: 'amt@stadt.example übernehmen' }).click();
  await expect(page.getByLabel('An', { exact: true })).toHaveValue('amt@stadt.example');
  await passtInDieBreite(page);
  await page.getByRole('link', { name: 'Zum Formular' }).click();
  await page.getByRole('button', { name: 'Ablegen und als erledigt markieren' }).click();
  await expect(page.locator('app-fassungsliste li')).toHaveCount(2);
  await expect(page.locator('app-fassungsliste')).toContainText('nur für dich zu sehen');
  await passtInDieBreite(page);

  await page.goto('/einstellungen/unterschrift');
  await expect(page.locator('main li').first()).toContainText('abgelegt');
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Unterschrift löschen' }).click();
  await page.getByRole('button', { name: 'Unterschrift löschen' }).click();
  await expect(hinterlegte).toHaveCount(0);
});
