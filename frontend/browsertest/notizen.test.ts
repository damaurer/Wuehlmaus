import { type Page, expect, test } from '@playwright/test';

/** Das Konto legt `deploy/pruefung/betrieb.sh` an. */
async function oeffne(page: Page, adresse: string) {
  await page.goto(adresse);
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

async function schreibe(page: Page, text: string) {
  await page.locator('textarea').fill(text);
  await page.getByRole('button', { name: 'Senden' }).click();
}

test('eine Notiz schreiben, finden, ändern, löschen und zurückholen', async ({ page }, {
  project,
}) => {
  const wort = `Kellerschlüssel${project.name}${Date.now()}`;
  await oeffne(page, '/dokumente');
  await page.getByRole('link', { name: 'Neue Notiz' }).click();
  await page.getByLabel('Text', { exact: true }).fill(`Der ${wort} hängt im Flur.`);
  await page.getByRole('button', { name: 'Speichern' }).click();
  const notiz = page.locator('app-notiz-abschnitt');
  await expect(notiz.getByText(`Der ${wort} hängt im Flur.`)).toBeVisible();
  const adresse = page.url();

  await notiz.getByRole('button', { name: 'Text ändern' }).click();
  await notiz.getByLabel('Text', { exact: true }).fill(`Der ${wort} liegt in der Garage.`);
  await notiz.getByRole('button', { name: 'Speichern' }).click();
  await expect(notiz.getByText('liegt in der Garage')).toBeVisible();
  await expect(
    page.locator('app-verlaufsliste').getByText('Text der Notiz geändert'),
  ).toBeVisible();

  const treffer = page.getByRole('listitem').filter({ hasText: wort });
  await expect(async () => {
    await page.goto(`/dokumente?frage=${wort}`);
    await expect(treffer.getByText('Garage').first()).toBeVisible({ timeout: 2_000 });
  }).toPass();

  await page.goto(adresse);
  await notiz.getByRole('button', { name: 'Notiz löschen' }).click();
  await expect(notiz.getByText('Die Notiz liegt jetzt im Papierkorb.')).toBeVisible();
  await notiz.getByRole('button', { name: 'Rückgängig machen' }).click();
  await expect(notiz.getByText('liegt in der Garage')).toBeVisible();
  await notiz.getByRole('button', { name: 'Notiz löschen' }).click();
  await expect(notiz.getByText('Die Notiz liegt jetzt im Papierkorb.')).toBeVisible();
  await page.goto(`/dokumente?frage=${wort}`);
  await expect(page.locator('main h1')).toBeVisible();
  await expect(treffer).toHaveCount(0);
});

test('der Chat merkt sich etwas, findet es wieder und vergisst es auf Wunsch', async ({ page }, {
  project,
}) => {
  const wort = `Fahrzeugbrief${project.name}${Date.now()}`;
  await oeffne(page, '/assistent');
  await schreibe(page, `Merke dir: Der ${wort} liegt im Tresor.`);
  const karte = page.locator('app-aktionskarte').last();
  await expect(karte.getByText(`Der ${wort} liegt im Tresor.`).first()).toBeVisible();
  await karte.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte.getByRole('button', { name: 'Rückgängig machen' })).toBeVisible();

  const gefunden = page.locator('app-dokumentkarte').filter({ hasText: wort });
  await expect(async () => {
    await page.goto('/assistent');
    await schreibe(page, `Wo liegt der ${wort}?`);
    await expect(gefunden.getByText('Notiz', { exact: true }).first()).toBeVisible({
      timeout: 5_000,
    });
  }).toPass();
  await expect(gefunden.getByText(`Der ${wort} liegt im Tresor.`).first()).toBeVisible();

  // Ein neues Gespräch: Im bisherigen schreibt vielleicht noch das LLM.
  await page.goto('/assistent');
  await schreibe(page, `Lösche die Notiz „${wort}“`);
  await karte.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte.getByRole('button', { name: 'Rückgängig machen' })).toBeVisible();
});
