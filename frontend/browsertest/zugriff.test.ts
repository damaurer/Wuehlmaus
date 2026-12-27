import { type Page, expect, test } from '@playwright/test';

/** Läuft als Letztes und lässt am Ende wieder alle das Dokument sehen. */
const PASSWORT = 'nur-fuer-die-pruefung';
const VORLAEUFIG = 'vorlaeufig-fuer-die-pruefung';

async function meldeAn(page: Page, anmeldename: string, passwort: string) {
  await page.getByLabel('Anmeldename').fill(anmeldename);
  await page.getByRole('textbox', { name: 'Passwort' }).fill(passwort);
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

async function schreibe(page: Page, nachricht: string) {
  await page.goto('/assistent');
  await page.getByRole('textbox').fill(nachricht);
  await page.getByRole('button', { name: 'Senden' }).click();
}

test('ein beschränktes Dokument gibt es für andere nicht, bis es wieder alle sehen dürfen', async ({
  page,
  browser,
}, { project }) => {
  const person = `zugriff-${project.name.toLowerCase()}-${Date.now()}`;
  await page.goto('/einstellungen');
  await meldeAn(page, 'pruefung', PASSWORT);
  const personen = page.locator('app-personen');
  await personen.getByRole('button', { name: 'Person anlegen' }).click();
  await personen.getByLabel('Name', { exact: true }).fill(person);
  await personen.getByLabel('Anmeldename').fill(person);
  await personen.locator('input[name=passwort]').fill(VORLAEUFIG);
  await personen.getByRole('button', { name: 'Konto anlegen' }).click();
  await expect(personen.getByText(`${person} kann sich jetzt anmelden`)).toBeVisible();

  await page.goto('/dokumente?wer=alle&frage=Gebührenbescheid');
  await page.getByRole('listitem').filter({ hasText: 'Bescheid.pdf' }).getByRole('link').click();
  const abschnitt = page.locator('app-beschraenkung-abschnitt');
  await expect(abschnitt).toContainText('Alle im Haushalt können es sehen.');
  const nummer = /\/dokumente\/(\d+)/.exec(page.url())![1]!;

  const context = await browser.newContext({
    locale: 'de-DE',
    baseURL: project.use.baseURL,
    viewport: page.viewportSize(),
  });
  const andere = await context.newPage();
  await andere.goto(`/dokumente/${nummer}`);
  await meldeAn(andere, person, VORLAEUFIG);
  await andere.locator('input[name=bisher]').fill(VORLAEUFIG);
  await andere.locator('input[name=neu]').fill(PASSWORT);
  await andere.locator('button[type=submit]').first().click();
  await expect(andere.locator('app-beschraenkung-abschnitt')).toContainText('Alle im Haushalt');

  await abschnitt.getByRole('button', { name: 'Ändern, wer es sieht' }).click();
  await abschnitt.getByRole('radio', { name: 'Nur bestimmte Personen und Gruppen' }).check();
  await expect(abschnitt).toContainText('Sichtbar nur für: Prüfung');
  await expect(abschnitt.getByText('Sieht es nicht mehr:')).toContainText(person);
  await passtInDieBreite(page);
  await abschnitt.getByRole('button', { name: 'Speichern' }).click();
  await expect(abschnitt).toContainText('Nur sichtbar für: Prüfung');
  await expect(page.locator('app-verlaufsliste')).toContainText('Nur noch sichtbar für: Prüfung');

  await andere.reload();
  await expect(andere.getByRole('heading', { name: 'Dokument nicht gefunden' })).toBeVisible();
  await schreibe(andere, `Öffne Dokument ${nummer}`);
  await expect(andere.getByText('Bescheid.pdf')).toHaveCount(0);

  await schreibe(page, `Wer kann Dokument ${nummer} sehen?`);
  await expect(page.getByText('Dieses Dokument ist nur sichtbar für: Prüfung.')).toBeVisible();
  await schreibe(page, `Alle dürfen Dokument ${nummer} wieder sehen`);
  const karte = page.locator('app-aktionskarte').last();
  await expect(karte).toContainText(person);
  await passtInDieBreite(page);
  await karte.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte).toContainText('Ausgeführt.');
  await andere.goto(`/dokumente/${nummer}`);
  await expect(andere.locator('app-beschraenkung-abschnitt')).toContainText('Alle im Haushalt');
  await context.close();
});

test('für einen Ordner zeigt die Vorschau, was sich ändern würde', async ({ page }) => {
  await page.goto('/dokumente');
  await meldeAn(page, 'pruefung', PASSWORT);
  await page.getByRole('link', { name: 'Zugriff auf Ordner' }).click();
  await expect(page.getByRole('heading', { name: 'Zugriff auf Ordner', level: 1 })).toBeFocused();
  const ordner = page.locator('main li').first();
  await ordner.getByRole('button', { name: /^Ändern, wer .+ sieht$/ }).click();
  await ordner.getByRole('radio', { name: 'Nur bestimmte Personen und Gruppen' }).check();
  await expect(ordner).toContainText('was später dazukommt');
  await passtInDieBreite(page);
  await ordner.getByRole('checkbox', { name: 'Prüfung', exact: true }).uncheck();
  await expect(ordner).toContainText('Damit würdest du dich selbst aussperren.');
  await page.reload();
  await expect(ordner).toContainText('Alle im Haushalt können es sehen.');
});
