import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

// Nur betrieb.sh startet dafür ein Keycloak, siehe deploy/pruefung/keycloak-realm.json.
test.skip(!process.env['WUEHLMAUS_KEYCLOAK'], 'Es läuft kein Keycloak.');

/** Kennt Keycloak die Person noch, steht ihr Name schon da, und es fragt nur nach dem Passwort. */
async function meldeAnBeiKeycloak(page: Page, bekannt = false) {
  if (!bekannt) {
    await page.locator('#username').fill('erika');
  }
  await page.locator('#password').fill(PASSWORT);
  await page.locator('#kc-login').click();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('mit einem verknüpften Konto geht die Anmeldung über Keycloak', async ({ page }) => {
  test.setTimeout(90_000);
  await page.goto('/einstellungen');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden', exact: true }).click();

  const konto = page.locator('app-mein-konto');
  await konto.getByRole('button', { name: 'Mit Keycloak verknüpfen' }).click();
  await konto.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await passtInDieBreite(page);
  await konto.getByRole('button', { name: 'Weiter zu Keycloak' }).click();
  await meldeAnBeiKeycloak(page);
  await expect(konto.getByText('Dein Konto ist jetzt mit Keycloak verknüpft.')).toBeVisible();
  // Die Angabe aus der Antwort steht nicht mehr in der Adresse.
  await expect(page).toHaveURL(/\/einstellungen$/);

  await konto.getByRole('button', { name: 'Abmelden' }).click();
  const zuKeycloak = page.getByRole('link', { name: 'Anmelden mit Keycloak' });
  await zuKeycloak.click();
  // Wer sich abgemeldet hat, kommt nicht ohne Passwort wieder hinein.
  await meldeAnBeiKeycloak(page, true);
  await expect(konto.getByText('Dein Konto ist seit')).toBeVisible();
  await expect(page).toHaveURL(/\/einstellungen$/);

  await konto.getByRole('button', { name: 'Verknüpfung lösen' }).click();
  await expect(konto.getByText('Die Verknüpfung ist gelöst.')).toBeVisible();
  await konto.getByRole('button', { name: 'Abmelden' }).click();
  await zuKeycloak.click();
  await meldeAnBeiKeycloak(page, true);
  await expect(page.getByText('ist hier kein Konto verknüpft')).toBeVisible();
  await passtInDieBreite(page);
});
