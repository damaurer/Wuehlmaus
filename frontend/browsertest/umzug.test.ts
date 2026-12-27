import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('Vom Umzug erfährt jeder mit einem eigenen Schreiben', async ({ page }, { project }) => {
  const name = `Kegelverein ${project.name[0]}${Date.now()}`;
  await page.goto('/ueberblick/vertraege/neu');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.getByLabel('Name', { exact: true }).fill(name);
  await page.getByRole('button', { name: 'Speichern' }).click();
  await expect(page).toHaveURL(/\/vertraege\/\d+$/);

  await page.goto('/ueberblick');
  await page.getByRole('link', { name: /^Umzug oder neue Bankverbindung/ }).click();
  await page.getByLabel('Gilt ab').fill('2031-05-01');
  await page.getByRole('button', { name: 'Liste erstellen' }).click();
  await expect(page.getByRole('alert')).toContainText(['neue Anschrift oder eine neue IBAN']);
  await page.getByLabel('Neue Anschrift').fill('Ahornweg 7, 12345 Musterstadt');
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Liste erstellen' }).click();
  const meldung = page.locator('p[tabindex="-1"][role=status]');
  await expect(meldung).toBeFocused();

  const karte = page.locator('app-empfaengerkarte').filter({ hasText: name });
  await expect(karte).toContainText(`Vertrag: ${name}`);
  await passtInDieBreite(page);

  // Das Schreiben hat die neuen Werte schon.
  await karte.getByRole('link', { name: /^Schreiben vorbereiten/ }).click();
  await expect(page.locator('main')).toContainText('Aus „Umzug oder neue Bankverbindung“');
  await expect(page.locator('main')).toContainText('01.05.2031');

  await page.goto('/ueberblick/umzug');
  await karte.getByRole('button', { name: /^Ist verschickt/ }).click();
  await expect(meldung).toContainText('steht jetzt unter „Verschickt“');
  await expect(karte).toContainText('Verschickt am');
  await karte.getByRole('button', { name: /^Ist erledigt/ }).click();
  await expect(karte).toContainText('Erledigt am');

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Ich ziehe um');
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(
    page.getByRole('link', { name: 'Umzug oder neue Bankverbindung öffnen' }).last(),
  ).toBeVisible({ timeout: 30_000 });

  // Der Test läuft noch einmal am Handy.
  await page.goto('/ueberblick/umzug');
  await page.getByRole('button', { name: 'Liste beenden' }).click();
  await page.getByRole('button', { name: 'Ja, beenden' }).click();
  await expect(meldung).toContainText('ist beendet');
  await expect(page.getByRole('button', { name: 'Liste erstellen' })).toBeVisible();
});
