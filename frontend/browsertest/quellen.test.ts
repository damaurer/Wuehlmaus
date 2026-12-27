import { expect, test } from '@playwright/test';

/** Konto, Dokumente und die Ordner `Downloads-PC` und `Downloads-Handy` legt `deploy/pruefung/betrieb.sh` an. */
test('Ordner für Scanner und Downloads hinzufügen, abschalten und im Chat wieder einschalten', async ({
  page,
}, { project }) => {
  const scanner = `Scanner ${project.name}-${Date.now()}`;
  const downloads = `Downloads ${project.name}-${Date.now()}`;

  await page.goto('/quellen');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.getByRole('heading', { name: 'Quellen', level: 1 })).toBeVisible();
  const bestand = page
    .getByRole('listitem')
    .filter({ hasText: 'Ordner mit vorhandenen Dokumenten' });
  await expect(bestand.getByText(/^\d+ Dokumente, neu/)).toBeVisible();

  await page.getByRole('button', { name: 'Quelle hinzufügen' }).click();
  await page.getByLabel('Name', { exact: true }).fill(scanner);
  await page.getByLabel('Wem gehört, was hier ankommt?').selectOption('Prüfung');
  await page.getByRole('button', { name: 'Quelle speichern' }).click();
  await expect(page.getByText(`„${scanner}“ ist angelegt.`)).toBeFocused();
  const zeile = page.getByRole('listitem').filter({ hasText: scanner });
  await expect(zeile.getByText(`Ordner in der Ablage: Eingang/${scanner}`)).toBeVisible();
  await expect(zeile.getByText('Alles gehört Prüfung.')).toBeVisible();

  await page.getByRole('button', { name: 'Quelle hinzufügen' }).click();
  await page.getByLabel('Vorhandener Ordner').check();
  await page.getByRole('button', { name: `Downloads-${project.name}` }).click();
  await expect(page.getByText(`Ausgewählt: Downloads-${project.name}`)).toBeVisible();
  await page.getByLabel('Name', { exact: true }).fill(downloads);
  await page.getByRole('button', { name: 'Quelle speichern' }).click();
  await expect(page.getByText(`„${downloads}“ ist angelegt.`)).toBeFocused();

  const schalter = page.getByRole('switch', { name: `Quelle ${scanner} einschalten` });
  await schalter.uncheck();
  await expect(zeile.getByText('Abgeschaltet', { exact: true })).toBeVisible();

  await page.goto('/assistent');
  await page.locator('textarea').fill(`Schalte „${scanner}“ wieder ein`);
  await page.locator('main form button').last().click();
  const karte = page.locator('app-aktionskarte').last();
  await expect(karte.getByText(scanner).first()).toBeVisible();
  await karte.getByRole('button', { name: 'Ausführen' }).click();
  await expect(karte.getByRole('button', { name: 'Rückgängig machen' })).toBeVisible();
  await page.goto('/quellen');
  await expect(schalter).toBeChecked();
});

/** Verbunden wird erst in `betrieb.sh`, gegen einen erfundenen Mailserver. */
test('Beim Verbinden eines Postfachs nach dem Server und der Sicht fragen', async ({ page }) => {
  await page.goto('/quellen');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.getByRole('button', { name: 'Postfach verbinden' }).click();
  await page.getByLabel('E-Mail-Adresse').fill('erika@example.org');
  await page.locator('input[name=passwort]').fill('nur-erfunden');
  await page.getByRole('button', { name: 'Anmelden und verbinden' }).click();
  await expect(page.locator('input[name=sicht]:invalid')).toHaveCount(2);
  await page.getByLabel('Nur ich').check();
  await page.getByRole('button', { name: 'Anmelden und verbinden' }).click();
  await expect(page.getByRole('alert').getByText('Trage ihn selbst ein')).toBeVisible();
  await expect(page.getByLabel('IMAP-Server')).toBeVisible();
});
