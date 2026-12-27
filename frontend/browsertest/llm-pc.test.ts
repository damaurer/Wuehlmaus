import { type Page, expect, test } from '@playwright/test';
import { type Server, createServer } from 'node:http';
import type { AddressInfo } from 'node:net';

/** Unter diesem Namen erreicht das Backend dieses Gerät. Läuft es ohne Docker, ist es `localhost`. */
const GERAET = process.env['WUEHLMAUS_GERAET'] ?? 'host.docker.internal';

/** Ein PC mit LLM. Im Schlaf trennt er jede Verbindung ohne ein Wort. Wach macht ihn der Test. */
let pc: Server;
let schlaeft = false;

test.beforeAll(async () => {
  pc = createServer((anfrage, antwort) => {
    if (schlaeft) {
      anfrage.socket.destroy();
      return;
    }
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
      const { stream } = JSON.parse(inhalt);
      const stueck = (wahl: object) =>
        JSON.stringify({
          id: '1',
          object: `chat.completion${stream ? '.chunk' : ''}`,
          created: 0,
          model: 'probe',
          choices: [{ index: 0, ...wahl }],
        });
      if (stream) {
        antwort.setHeader('Content-Type', 'text/event-stream');
        const text = { delta: { content: 'Guten Morgen.' }, finish_reason: null };
        const schluss = stueck({ delta: {}, finish_reason: 'stop' });
        antwort.end(`data: ${stueck(text)}\n\ndata: ${schluss}\n\ndata: [DONE]\n\n`);
      } else {
        const message = { role: 'assistant', content: 'Bereit.' };
        antwort.setHeader('Content-Type', 'application/json');
        antwort.end(stueck({ message, finish_reason: 'stop' }));
      }
    });
  });
  await new Promise<void>((weiter) => pc.listen(0, '0.0.0.0', weiter));
});

test.afterAll(() => {
  pc.closeAllConnections();
  pc.close();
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

const bereich = (page: Page) => page.locator('app-llm-pc');

/** Das Konto legt `deploy/pruefung/betrieb.sh` an. */
test.beforeEach(async ({ page }) => {
  schlaeft = false;
  await page.goto('/einstellungen');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Einstellungen', level: 1 })).toBeVisible();
  await aendere(page, 'PUT', '/api/llm', {
    adresse: `http://${GERAET}:${(pc.address() as AddressInfo).port}`,
    modell: 'probe',
    ausserhalbBestaetigt: false,
  });
  await expect
    .poll(async () => (await (await page.request.get('/api/llm')).json()).zustand, {
      timeout: 30_000,
    })
    .toBe('BEREIT');
});

test.afterEach(({ page }) => aendere(page, 'DELETE', '/api/llm'));

test('der LLM-PC lässt sich einrichten, testen und mit einer Frage wecken', async ({ page }) => {
  test.setTimeout(120_000);
  await page.reload();
  await bereich(page).getByRole('button', { name: 'Wecken einrichten' }).click();
  await bereich(page).getByLabel('MAC-Adresse der Netzwerkkarte').fill('keine');
  await bereich(page).getByRole('button', { name: 'Speichern' }).click();
  await expect(bereich(page).getByRole('alert')).toContainText('zwölf Ziffern');
  await bereich(page).getByLabel('MAC-Adresse der Netzwerkkarte').fill('3C-7C-3F-12-A4-9E');
  await bereich(page).getByRole('button', { name: 'Speichern' }).click();
  await expect(bereich(page)).toContainText('Weckt 3C:7C:3F:12:A4:9E');

  schlaeft = true;
  await bereich(page).getByRole('button', { name: 'Jetzt testen' }).click();
  await expect(bereich(page)).toContainText('Wartet, bis der PC antwortet …');
  schlaeft = false;
  await expect(bereich(page)).toContainText(/LLM bereit nach \d+ Sekunde/, { timeout: 15_000 });

  // Unter 127.0.0.1 fände das Programm auf dem PC nur sich selbst.
  await expect(bereich(page)).toContainText('Diese Adresse gilt nur auf diesem Gerät.');
  await expect(bereich(page).getByRole('button', { name: 'Programm für Windows' })).toBeDisabled();

  schlaeft = true;
  await page.goto('/assistent');
  const frage = page.getByRole('textbox', { name: 'Nachricht an den Assistenten' });
  await frage.fill('Wie geht es dir heute?');
  await page.getByRole('button', { name: 'Senden' }).click();
  const karte = page.getByRole('region', { name: 'LLM-PC fährt hoch' });
  await expect(karte).toBeVisible({ timeout: 15_000 });
  schlaeft = false;
  await expect(page.getByText('Guten Morgen.')).toBeVisible({ timeout: 15_000 });
  await expect(karte).toHaveCount(0);
});
