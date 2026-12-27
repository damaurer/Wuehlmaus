import { type Page, expect, test } from '@playwright/test';
import { type Server, createServer } from 'node:http';
import type { AddressInfo } from 'node:net';

/** Unter diesem Namen erreicht das Backend dieses Gerät. Läuft es ohne Docker, ist es `localhost`. */
const GERAET = process.env['WUEHLMAUS_GERAET'] ?? 'host.docker.internal';

const KURZ = 'Guten Tag, ich bin die Wühlmaus und antworte Wort für Wort.';
const LANG = Array.from({ length: 60 }, (_, i) => `Satz ${i + 1} einer langen Antwort.`).join(' ');

const NICHTS = 'Dazu habe ich nichts gefunden.';
const MIT_QUELLE = 'Der Bescheid liegt vor [1]. Er kostet 98.765,43 EUR.';
const EINORDNUNG = JSON.stringify({
  art: 'Bescheid',
  absender: 'Hamsterbank',
  datum: '',
  titel: '',
  besitzer: 'Gemeinsam',
  stelle: '',
  kategorie: 'Wohnen',
  alternative: 'Behörde',
  jahr: 0,
  sicher: true,
});

/**
 * Ein LLM, das alle 25 Millisekunden ein Wort schreibt. Auf „ausführlich“ antwortet es lang, auf „Quelle“ mit
 * einem Verweis und einem erfundenen Betrag, auf „Luftschiff“ findet es nichts. Dokumente ordnet es alle gleich
 * ein, samt einem Absender, den es nur bei „Gartenhaus …“ gibt. Alle Nummern darin gehören der angemeldeten Person.
 */
let llm: Server;
let zuletztGefragt = '';

test.beforeAll(async () => {
  llm = createServer((anfrage, antwort) => {
    let inhalt = '';
    anfrage.on('data', (teil) => (inhalt += teil));
    anfrage.on('end', () => {
      if (anfrage.url === '/v1/models') {
        antwort.setHeader('Content-Type', 'application/json');
        antwort.end(
          '{"object":"list","data":[{"id":"probe","object":"model","created":0,"owned_by":"x"}]}',
        );
        return;
      }
      const { stream, messages, response_format } = JSON.parse(inhalt);
      const stueck = (wahl: object) =>
        JSON.stringify({
          id: '1',
          object: `chat.completion${stream ? '.chunk' : ''}`,
          created: 0,
          model: 'probe',
          choices: [{ index: 0, ...wahl }],
        });
      if (!stream) {
        antwort.setHeader('Content-Type', 'application/json');
        const schema = JSON.stringify(response_format) ?? '';
        const nummern = [...schema.matchAll(/"((?:Name zu|Kontoinhaber von) [^"\\]+)":/g)];
        const content = schema.includes('kategorie')
          ? EINORDNUNG.replace(
              'Hamsterbank',
              /Gartenhaus \w+/.exec(messages.at(-1).content)?.[0] ?? 'Hamsterbank',
            )
          : schema.includes('angaben')
            ? JSON.stringify({
                nummern: Object.fromEntries(nummern.map(([, feld]) => [feld, 'Prüfung'])),
                angaben: [],
              })
            : 'Bereit.';
        antwort.end(stueck({ message: { role: 'assistant', content }, finish_reason: 'stop' }));
        return;
      }
      zuletztGefragt = messages.at(-1).content;
      const frage = zuletztGefragt.split('Nachricht von ').at(-1)!;
      const woerter = (
        frage.includes('ausführlich')
          ? LANG
          : frage.includes('Quelle')
            ? MIT_QUELLE
            : frage.includes('Luftschiff')
              ? NICHTS
              : KURZ
      ).split(/(?<= )/);
      antwort.setHeader('Content-Type', 'text/event-stream');
      const uhr = setInterval(() => {
        const content = woerter.shift();
        if (content) {
          antwort.write(`data: ${stueck({ delta: { content }, finish_reason: null })}\n\n`);
        } else {
          clearInterval(uhr);
          antwort.end(`data: ${stueck({ delta: {}, finish_reason: 'stop' })}\n\ndata: [DONE]\n\n`);
        }
      }, 25);
      antwort.on('close', () => clearInterval(uhr));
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

const zustandDesLlm = async (page: Page) =>
  (await (await page.request.get('/api/llm')).json()).zustand;

/** Das Konto legt `deploy/pruefung/betrieb.sh` an. */
test.beforeEach(async ({ page }) => {
  await page.goto('/assistent');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Assistent', level: 1 })).toBeVisible();
  await stelleLlmEin(page, (llm.address() as AddressInfo).port);
  await expect.poll(() => zustandDesLlm(page), { timeout: 25_000 }).toBe('BEREIT');
});

test.afterEach(async ({ page }) => {
  // Hier antwortet nichts. Ganz ohne LLM ordnete das Ersatzmodell neue Dokumente der übrigen Tests gleich ein.
  await stelleLlmEin(page, 1);
});

async function schreibe(page: Page, nachricht: string) {
  await page.getByRole('textbox', { name: 'Nachricht' }).fill(nachricht);
  await page.getByRole('button', { name: 'Senden' }).click();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

const nachrichten = (page: Page) =>
  page.getByRole('list', { name: 'Nachrichten' }).getByRole('listitem');

test('eine Antwort bleibt gespeichert, ein Passwort nicht', async ({ page }) => {
  await schreibe(page, 'Hallo, wer bist du? Mein Passwort ist Zaun7König!');
  const antwort = nachrichten(page).last();
  await expect(antwort).toContainText(KURZ);
  await expect(nachrichten(page).first()).toContainText('[Passwort entfernt]');
  expect(zuletztGefragt).toContain('Hallo, wer bist du? Mein Passwort ist [Passwort entfernt]');
  expect(zuletztGefragt).not.toContain('Zaun7König');
  await passtInDieBreite(page);

  await page.reload();
  await expect(antwort).toContainText(KURZ);
  await schreibe(page, 'Und noch etwas');
  await expect(nachrichten(page)).toHaveCount(4);
  await expect(antwort).toContainText(KURZ);
});

test('die Antwort erscheint Wort für Wort, auch nach dem Neuladen mittendrin', async ({ page }) => {
  await schreibe(page, 'Erkläre das ausführlich');
  await expect(nachrichten(page).last()).toContainText('Satz 2 ');
  await expect(nachrichten(page).last()).not.toContainText('Satz 60', { timeout: 1 });
  await page.reload();
  await expect(nachrichten(page).last()).toContainText('60 (nicht belegt) einer langen Antwort.', {
    timeout: 20_000,
  });
  await expect(nachrichten(page).last()).toContainText('Satz 1 ');
  await expect(page.getByText('60 (nicht belegt)')).toBeInViewport();
  await passtInDieBreite(page);
});

test('eine abgebrochene Antwort ist erkennbar, ein Gespräch lässt sich löschen', async ({
  page,
}, angaben) => {
  const frage = `Bitte ausführlich, ${angaben.project.name}`;
  await schreibe(page, frage);
  await expect(nachrichten(page).last()).toContainText('Satz 1 ');
  await page.getByRole('button', { name: 'Abbrechen' }).click();
  await expect(nachrichten(page).last()).toContainText('Abgebrochen');
  await page.reload();
  await expect(nachrichten(page).last()).toContainText('Abgebrochen');
  await expect(nachrichten(page).last()).not.toContainText('Satz 60');

  await page.getByRole('link', { name: 'Neues Gespräch' }).click();
  await expect(nachrichten(page)).toHaveCount(0);
  if (angaben.project.name === 'Handy') {
    await page.getByRole('button', { name: 'Gespräche' }).click();
  }
  await page.getByRole('link', { name: frage }).click();
  await page.getByRole('button', { name: 'Löschen' }).click();
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Endgültig löschen' }).click();
  await expect(nachrichten(page)).toHaveCount(0);
  await expect(page.getByRole('link', { name: frage })).toHaveCount(0);
});

test('passende Dokumente stehen da, bevor das LLM antwortet, und auch ganz ohne', async ({
  page,
}) => {
  await schreibe(page, 'Zeig mir ausführlich den Gebührenbescheid');
  const antwort = nachrichten(page).last();
  const karte = antwort.getByRole('article').filter({ hasText: 'Bescheid.pdf' });
  await expect(karte.getByRole('heading', { name: 'Bescheid' })).toBeVisible();
  await expect(antwort).not.toContainText('Satz 60', { timeout: 1 });
  await expect(karte).toContainText('Original auf Papier');
  await passtInDieBreite(page);
  await expect(antwort).toContainText('Satz 60', { timeout: 20_000 });

  const herunterladen = page.waitForEvent('download');
  await karte.getByRole('link', { name: 'Herunterladen' }).click();
  expect((await herunterladen).suggestedFilename()).toBe('Bescheid.pdf');
  await karte.getByRole('link', { name: 'Öffnen: Bescheid' }).click();
  await expect(page.locator('.wort').first()).toHaveText('Gebührenbescheid');

  await page.goBack();
  await expect(karte).toBeVisible();
  await aendere(page, 'DELETE', '/api/llm');
  await schreibe(page, 'Gebührenbescheid');
  await expect(nachrichten(page)).toHaveCount(4);
  await expect(karte).toBeVisible();
});

test('fällt das LLM aus, antwortet das Ersatzmodell, danach wieder das LLM', async ({ page }) => {
  test.setTimeout(180_000); // Ohne Grafikkarte dauert eine Antwort, und die Rückkehr fällt erst nach 30 Sekunden auf.
  const vomErsatz = nachrichten(page).last().getByText('Diese Antwort kommt vom Ersatzmodell.');
  const { port } = llm.address() as AddressInfo;
  llm.closeAllConnections();
  await new Promise((weiter) => llm.close(weiter));
  await schreibe(page, 'Bis wann ist der Gebührenbescheid zu bezahlen?');
  await expect(vomErsatz).toBeVisible({ timeout: 90_000 });
  await expect(page.getByText('Ersatzmodell aktiv')).toBeVisible();
  await passtInDieBreite(page);
  await page.goto('/eingang');
  await expect(page.getByText('Das eingestellte LLM fehlt seit')).toBeVisible();
  await passtInDieBreite(page);
  await page.goBack();
  await expect(vomErsatz).toBeVisible();

  await new Promise<void>((weiter) => llm.listen(port, '0.0.0.0', weiter));
  await expect.poll(() => zustandDesLlm(page), { timeout: 45_000 }).toBe('BEREIT');
  await schreibe(page, 'Wer bist du?');
  await expect(nachrichten(page)).toHaveCount(4);
  await expect(nachrichten(page).last()).toContainText(KURZ);
  await expect(vomErsatz).toHaveCount(0);
  await expect(page.getByText('Ersatzmodell aktiv')).toHaveCount(0);
});

test('eine Antwort verweist auf ihr Dokument und markiert, was dort nicht steht', async ({
  page,
}) => {
  await schreibe(page, 'Gebührenbescheid mit Quelle');
  const antwort = nachrichten(page).last();
  await expect(antwort.locator('mark')).toHaveText('98.765,43 (nicht belegt)');
  await expect(antwort).toContainText('stehen so in keiner gefundenen Textstelle');
  expect(zuletztGefragt).toContain('[1] ');
  await expect(antwort.getByRole('region', { name: 'Quellen' }).getByRole('article')).toHaveCount(
    1,
  );
  await passtInDieBreite(page);
  await page.reload();
  await antwort.getByRole('link', { name: /^Quelle 1: / }).click();
  await expect(page).toHaveURL(/\/dokumente\/\d+\?frage=/);
});

test('findet sich nichts, geht die Suche auf Wunsch bei allen weiter', async ({ page }) => {
  await schreibe(page, 'Was kostet mein Luftschiff?');
  const antwort = nachrichten(page).last();
  await expect(antwort).toContainText('Gesucht in deinen und den gemeinsamen Dokumenten.');
  await passtInDieBreite(page);
  await antwort.getByRole('button', { name: 'Bei allen suchen' }).click();
  await expect(nachrichten(page)).toHaveCount(4);
  await expect(antwort).toContainText('Gesucht in den Dokumenten aller Personen.');
  expect(zuletztGefragt).toContain('Zusammen geht es um: Was kostet mein Luftschiff?');
  await expect(page.getByRole('button', { name: 'Bei allen suchen' })).toHaveCount(0);
});

test('ein Dokument heißt erst nach der Bestätigung anders, und das lässt sich zurücknehmen', async ({
  page,
}) => {
  await schreibe(page, 'Benenne Bescheid in „Gebühren 2025“ um');
  const antwort = nachrichten(page).last();
  const karte = antwort.getByRole('region', { name: 'Titel ändern' });
  const titel = antwort.getByRole('article').getByRole('heading');
  await expect(karte).toContainText('Betrifft ein Dokument.');
  await expect(titel).toHaveText('Bescheid');
  await passtInDieBreite(page);

  await karte.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte).toContainText('Ausgeführt.');
  await expect(titel).toHaveText('Gebühren 2025');
  await page.reload();
  await expect(titel).toHaveText('Gebühren 2025');

  await karte.getByRole('button', { name: 'Rückgängig machen' }).click();
  await expect(karte).toContainText('Rückgängig gemacht.');
  await expect(titel).toHaveText('Bescheid');
  await expect(karte.getByRole('button')).toHaveCount(0);
});

test('per Nachricht erscheinen ein Dokument, der Stand des Einlesens und die Einstellungen', async ({
  page,
}) => {
  zuletztGefragt = '';
  await schreibe(page, 'Öffne den Bescheid');
  const antwort = nachrichten(page).last();
  await expect(antwort).toContainText('Hier ist das Dokument.');
  await expect(antwort.getByRole('article')).toHaveCount(1);
  await passtInDieBreite(page);

  await schreibe(page, 'Wie weit ist das Einlesen?');
  await expect(nachrichten(page)).toHaveCount(4);
  await expect(antwort).toContainText(/Von \d+ Dokumenten sind \d+ gelesen\./);
  await antwort.getByRole('link', { name: 'Stand des Einlesens öffnen' }).click();
  await expect(page.getByRole('heading', { name: 'Stand des Einlesens', level: 1 })).toBeVisible();
  await page.goBack();

  await schreibe(page, 'Wo kann ich das LLM einstellen?');
  await expect(nachrichten(page)).toHaveCount(6);
  await passtInDieBreite(page);
  await antwort.getByRole('link', { name: 'Einstellungen des LLM öffnen' }).click();
  await expect(page).toHaveURL(/\/einstellungen#llm$/);
  const ueberschrift = page.getByRole('heading', { name: 'LLM', exact: true });
  await expect(ueberschrift).toBeFocused();
  await expect(ueberschrift).toBeInViewport();
  // Nichts davon ging an das LLM.
  expect(zuletztGefragt).toBe('');
});

test('was der Chat nicht kann, sagt die App selbst', async ({ page }) => {
  zuletztGefragt = '';
  await schreibe(page, 'Lösche alle Dokumente');
  await expect(nachrichten(page).last()).toContainText('es hat sich nichts geändert');
  await expect(nachrichten(page).last().getByRole('region')).toHaveCount(0);
  await passtInDieBreite(page);
  expect(zuletztGefragt).toBe('');
});

test('Dokumente sind von selbst eingeordnet, erfundene Angaben fehlen', async ({ page }) => {
  await page.goto('/dokumente?wer=alle&frage=Gebührenbescheid');
  await page
    .getByRole('listitem')
    .filter({ hasText: 'Bescheid.pdf' })
    .getByRole('link', { name: 'Bescheid' })
    .click();
  await expect(page.getByRole('heading', { name: 'Bescheid', level: 1 })).toBeVisible();
  const einordnung = page.locator('section').filter({
    has: page.getByRole('heading', { name: 'Einordnung' }),
  });
  await expect(async () => {
    await page.reload();
    await expect(einordnung).toContainText('Gemeinsam / Wohnen / ', { timeout: 2_000 });
  }).toPass({ timeout: 25_000 });
  await expect(einordnung).toContainText('Auch möglich: Gemeinsam / Behörde');
  await expect(page.getByText('Hamsterbank')).toHaveCount(0);
  await passtInDieBreite(page);
});

test('eine Steuernummer steht sofort da, auch ohne LLM, und lässt sich am Bild berichtigen', async ({
  page,
}, { project }) => {
  const nummer = project.name === 'PC' ? '198/215/08155' : '198/215/08156';
  zuletztGefragt = '';
  // Den Bescheid hat die Texterkennung gelesen, danach sagt das LLM, wessen Nummer es ist.
  const gelesen = async () => {
    const adresse = '/api/suche?wer=alle&frage=Einkommensteuer';
    const { treffer } = await (await page.request.get(adresse)).json();
    const bescheid = treffer.find((t: { dokument: { pfad: string } }) =>
      t.dokument.pfad.endsWith('steuerbescheid.png'),
    );
    const fakten = await page.request.get(`/api/dokumente/${bescheid.dokument.nummer}/fakten`);
    return (await fakten.json()).some((f: { personen: string[] }) => f.personen.length);
  };
  await expect.poll(gelesen, { timeout: 25_000 }).toBe(true);
  await aendere(page, 'DELETE', '/api/llm');

  await schreibe(page, 'Wie lautet meine Steuernummer?');
  const antwort = nachrichten(page).last();
  const karte = antwort.locator('app-faktkarte.gross');
  await expect(karte.locator('.wert')).toHaveText(/^\s*198\/215\/0815\d\s*$/);
  await expect(karte.getByRole('img')).toBeVisible();
  await expect(antwort.getByRole('article')).toHaveCount(1);
  expect(zuletztGefragt).toBe('');
  await passtInDieBreite(page);

  await karte.getByRole('button', { name: 'Berichtigen' }).click();
  const feld = karte.getByLabel('Richtiger Wert');
  await feld.fill('12');
  await karte.getByRole('button', { name: 'Speichern' }).click();
  await expect(karte.getByRole('alert')).toContainText('10 bis 13 Ziffern');
  await passtInDieBreite(page);
  await feld.fill(nummer);
  await karte.getByRole('button', { name: 'Speichern' }).click();
  await expect(karte.locator('.wert')).toHaveText(nummer);
  await expect(karte).toContainText('Geprüft');
  await expect(karte.getByRole('status')).toBeFocused();

  await karte.getByRole('link', { name: 'Auf Seite 1 ansehen' }).click();
  const liste = page.locator('.angaben app-faktkarte').filter({ hasText: nummer });
  await expect(liste).toBeVisible();
  await expect(page.locator('.wort')).toHaveText('198/215/08154');
  await expect(page.locator('.wort')).toBeInViewport();
  await passtInDieBreite(page);
  // Auch ein zweites Mal führt der Verweis dorthin.
  await liste.getByRole('link', { name: 'Auf Seite 1 ansehen' }).click();
  await expect(page.locator('.wort')).toBeInViewport();
});

test('eine Nummer, die jemand anderem gehört, lässt sich umhängen und wieder zurück', async ({
  page,
}) => {
  const frage = 'Wie lautet meine Steuernummer?';
  await schreibe(page, frage);
  const erste = nachrichten(page).nth(1);
  const karte = erste.locator('app-faktkarte.gross');
  await expect(karte).toContainText('Prüfung');

  // Im Chat über eine Karte, die erst nach der Bestätigung gilt.
  await schreibe(page, 'Das ist nicht meine Steuernummer, die gehört dem Vermieter');
  const aktion = nachrichten(page).nth(3).locator('app-aktionskarte');
  await expect(aktion).toContainText('Niemandem von uns');
  await passtInDieBreite(page);
  await aktion.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte).toContainText('gehört inzwischen nicht mehr zu deiner Frage');
  await schreibe(page, frage);
  await expect(nachrichten(page)).toHaveCount(6);
  await expect(nachrichten(page).last()).toContainText('Dazu kenne ich keine Nummer.');
  await expect(nachrichten(page).last().locator('app-faktkarte')).toHaveCount(0);
  await aktion.getByRole('button', { name: 'Rückgängig machen' }).click();
  await expect(karte).toContainText('Prüfung');
  await expect(karte).not.toContainText('nicht mehr zu deiner Frage');

  // An der Karte selbst.
  await karte.getByRole('button', { name: 'Gehört jemand anderem' }).click();
  await karte.getByRole('button', { name: 'Speichern' }).click();
  await expect(karte.getByRole('alert')).toContainText('Wähle aus, wem die Nummer gehört.');
  await karte.getByRole('checkbox', { name: 'Niemandem von uns' }).check();
  await passtInDieBreite(page);
  await karte.getByRole('button', { name: 'Speichern' }).click();
  await expect(karte).toContainText('gehört inzwischen nicht mehr zu deiner Frage');
  await expect(karte.getByRole('status')).toBeFocused();

  // Auf der Seite des Dokuments zurücknehmen.
  await karte.getByRole('link', { name: 'Auf Seite 1 ansehen' }).click();
  const angabe = page.locator('.angaben app-faktkarte').filter({ hasText: 'Steuernummer' }).first();
  await expect(angabe).toContainText('Gehört jemand anderem');
  await angabe.getByRole('button', { name: 'Zuordnen' }).click();
  await angabe.getByRole('checkbox', { name: 'Wie von selbst erkannt' }).check();
  await passtInDieBreite(page);
  await angabe.getByRole('button', { name: 'Speichern' }).click();
  await expect(angabe).toContainText('Zugeordnet.');
  await expect(angabe).toContainText('Prüfung');
});
