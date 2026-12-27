import { type Page, expect, test } from '@playwright/test';
import { type Server, createServer } from 'node:http';
import type { AddressInfo } from 'node:net';

/** Unter diesem Namen erreicht das Backend dieses Gerät. Läuft es ohne Docker, ist es `localhost`. */
const GERAET = process.env['WUEHLMAUS_GERAET'] ?? 'host.docker.internal';

/** Antwortet wie SearXNG und merkt sich, wonach gefragt wurde. */
let suche: Server;
let gesucht: (string | null)[] = [];

test.beforeAll(async () => {
  suche = createServer((anfrage, antwort) => {
    gesucht.push(new URL(anfrage.url!, 'http://suche').searchParams.get('q'));
    antwort.setHeader('Content-Type', 'application/json');
    antwort.end(
      JSON.stringify({
        results: [
          {
            title: 'Rosen richtig schneiden',
            url: 'https://garten.example/rosen',
            content: 'Der beste Zeitpunkt ist die Forsythienblüte im März oder April.',
          },
          {
            title: 'Rosenschnitt im Frühjahr',
            url: 'https://ratgeber.example/garten/rosenschnitt',
            content:
              'Beetrosen auf drei bis fünf Augen zurückschneiden, Kletterrosen nur auslichten.',
          },
        ],
        unresponsive_engines: [],
      }),
    );
  });
  await new Promise<void>((weiter) => suche.listen(0, '0.0.0.0', weiter));
});

test.afterAll(() => {
  suche.closeAllConnections();
  suche.close();
});

/** Das Konto legt `deploy/pruefung/betrieb.sh` an. */
test.beforeEach(async ({ page }) => {
  gesucht = [];
  await page.goto('/einstellungen');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Einstellungen', level: 1 })).toBeVisible();
});

const bereich = (page: Page) => page.locator('app-websuche');

test.afterEach(async ({ page }) => {
  await page.goto('/einstellungen');
  await bereich(page).getByRole('button', { name: 'Websuche ausschalten', exact: true }).click();
  await bereich(page).getByRole('button', { name: 'Ja, ausschalten' }).click();
  await expect(bereich(page)).toContainText('Die Websuche ist aus.');
});

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('ins Web geht nur, was die Person gesehen und erlaubt hat', async ({ page }) => {
  await expect(bereich(page)).toContainText('Die Websuche ist aus.');
  await bereich(page).getByRole('button', { name: 'Websuche einrichten' }).click();
  await bereich(page)
    .getByRole('textbox', { name: 'Adresse' })
    .fill(`http://${GERAET}:${(suche.address() as AddressInfo).port}`);
  await bereich(page).getByRole('button', { name: 'Speichern' }).click();
  await expect(bereich(page).getByRole('button', { name: 'Suche ausprobieren' })).toBeVisible();
  await passtInDieBreite(page);
  // Auch das Einrichten sucht noch nichts.
  expect(gesucht).toEqual([]);

  await page.goto('/assistent');
  await page
    .getByRole('textbox', { name: 'Nachricht' })
    .fill('Suche im Web nach Rosen schneiden DE02 1203 0000 0000 2020 51');
  await page.getByRole('button', { name: 'Senden' }).click();
  const karte = page.getByRole('region', { name: 'Im Web suchen' });
  const suchtext = karte.getByRole('textbox', { name: 'Suchtext' });
  await expect(suchtext).toHaveValue('Rosen schneiden DE02 1203 0000 0000 2020 51');
  await expect(karte.locator('mark')).toHaveText('DE02 1203 0000 0000 2020 51');
  const suchen = karte.getByRole('button', { name: 'Im Web suchen' });
  await expect(suchen).toBeDisabled();
  await passtInDieBreite(page);

  await karte.getByRole('checkbox').check();
  await expect(suchen).toBeEnabled();
  await suchtext.fill('Rosen schneiden');
  await expect(karte.getByRole('checkbox')).toHaveCount(0);
  await expect(suchen).toBeEnabled();
  expect(gesucht).toEqual([]);

  await suchen.click();
  const treffer = karte.getByRole('link', { name: 'Rosen richtig schneiden' });
  await expect(treffer).toHaveAttribute('href', 'https://garten.example/rosen');
  await passtInDieBreite(page);
  expect(gesucht).toEqual(['Rosen schneiden']);

  await page.reload();
  await expect(suchtext).toHaveValue('Rosen schneiden');
  await expect(karte).toContainText('Zuletzt gesucht');
  expect(gesucht).toHaveLength(1);
});
