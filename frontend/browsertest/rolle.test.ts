import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';
const VORLAEUFIG = 'vorlaeufig-fuer-die-pruefung';

async function meldeAn(page: Page, name: string, passwort: string) {
  await page.goto('/einstellungen');
  await page.getByLabel('Anmeldename').fill(name);
  await page.getByRole('textbox', { name: 'Passwort' }).fill(passwort);
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('eine neue Rolle gilt sofort, auch wo die Person schon angemeldet ist', async ({
  page,
  browser,
}, { project }) => {
  test.setTimeout(90_000);
  const person = `rolle-${project.name.toLowerCase()}-${Date.now()}`;
  await meldeAn(page, 'pruefung', PASSWORT);
  const personen = page.locator('app-personen');
  await personen.getByRole('button', { name: 'Person anlegen' }).click();
  await personen.getByLabel('Name', { exact: true }).fill(person);
  await personen.getByLabel('Anmeldename').fill(person);
  await personen.locator('input[name=passwort]').fill(VORLAEUFIG);
  await personen.getByRole('button', { name: 'Konto anlegen' }).click();
  await expect(personen.getByText(`${person} kann sich jetzt anmelden`)).toBeVisible();

  const context = await browser.newContext({
    locale: 'de-DE',
    baseURL: project.use.baseURL,
    viewport: page.viewportSize(),
  });
  const andere = await context.newPage();
  await meldeAn(andere, person, VORLAEUFIG);
  await andere.locator('input[name=bisher]').fill(VORLAEUFIG);
  await andere.locator('input[name=neu]').fill(PASSWORT);
  await andere.locator('button[type=submit]').first().click();
  await expect(andere.locator('app-mein-konto')).toBeVisible();
  await expect(andere.locator('app-personen')).toHaveCount(0);

  const zeile = personen.getByRole('listitem').filter({ hasText: person });
  await zeile.getByRole('button', { name: `${person} zum Verwalter machen` }).click();
  const frage = zeile.getByRole('group');
  await expect(frage).toBeFocused();
  await expect(frage).toContainText(`Auch dir kann ${person} die Rolle nehmen.`);
  await passtInDieBreite(page);
  await frage.getByRole('button', { name: 'Zum Verwalter machen' }).click();
  await expect(personen.getByRole('status')).toHaveText(`${person} ist jetzt Verwalter.`);
  await expect(zeile).toContainText(`${person}, Verwalter`);

  // Ohne neue Anmeldung und ohne Neuladen: Es genügt, die Einstellungen wieder zu öffnen.
  await andere.getByRole('link', { name: 'Assistent' }).first().click();
  await expect(andere).toHaveURL(/assistent/);
  await andere.goBack();
  const beiAnderen = andere.locator('app-personen');
  await expect(beiAnderen).toBeVisible();
  const eigene = beiAnderen.getByRole('listitem').filter({ hasText: `${person} (du)` });
  await expect(eigene).toBeVisible();
  await expect(eigene.getByRole('button')).toHaveCount(0);

  await zeile.getByRole('button', { name: `Verwalterrolle entziehen: ${person}` }).click();
  await zeile
    .getByRole('group')
    .getByRole('button', { name: 'Verwalterrolle entziehen', exact: true })
    .click();
  await expect(personen.getByRole('status')).toHaveText(`${person} ist kein Verwalter mehr.`);

  // Auf dem anderen Gerät stehen die Knöpfe noch da. Der nächste Versuch scheitert, dann verschwinden sie.
  const abgelehnt = andere.waitForResponse((antwort) => antwort.url().endsWith('/rolle'));
  await beiAnderen
    .getByRole('button', { name: /^Verwalterrolle entziehen: / })
    .first()
    .click();
  await beiAnderen
    .getByRole('group')
    .getByRole('button', { name: 'Verwalterrolle entziehen', exact: true })
    .click();
  expect((await abgelehnt).status()).toBe(403);
  await expect(beiAnderen).toHaveCount(0);
  await expect(andere.locator('app-mein-konto')).toBeVisible();
  await context.close();

  // Spätere Tests zählen die Personen nicht mit, wenn sie gesperrt sind.
  await zeile.getByRole('button', { name: `${person} sperren`, exact: true }).click();
  await expect(zeile).toContainText('gesperrt');
});
