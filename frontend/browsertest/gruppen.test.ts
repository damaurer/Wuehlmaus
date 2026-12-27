import { expect, test } from '@playwright/test';

test('der Verwalter legt eine Gruppe an, ändert und löscht sie', async ({ page }, { project }) => {
  const kennung = `${project.name.toLowerCase()}-${Date.now()}`;
  const [person, gruppe] = [`Lina ${kennung}`, `Eltern ${kennung}`];

  // Der Weg dorthin führt auch über den Chat.
  await page.goto('/assistent');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('textarea').fill('Lege eine Gruppe für die Eltern an');
  await page.locator('main form button').last().click();
  await page.getByRole('link', { name: 'Gruppen öffnen' }).last().click();
  await expect(page.getByRole('heading', { name: 'Gruppen' })).toBeFocused();

  const personen = page.locator('app-personen');
  await personen.getByRole('button', { name: 'Person anlegen' }).click();
  await personen.getByLabel('Name', { exact: true }).fill(person);
  await personen.getByLabel('Anmeldename').fill(kennung);
  await personen.locator('input[name=passwort]').fill('vorlaeufig-fuer-die-pruefung');
  await personen.getByRole('button', { name: 'Konto anlegen' }).click();

  const gruppen = page.locator('app-gruppen');
  await gruppen.getByRole('button', { name: 'Gruppe anlegen' }).click();
  await gruppen.getByLabel('Name der Gruppe').fill(gruppe);
  await gruppen.getByRole('checkbox', { name: person }).check();
  await gruppen.getByRole('button', { name: 'Gruppe speichern' }).click();
  await expect(gruppen.getByText(`Die Gruppe „${gruppe}“ ist angelegt.`)).toBeFocused();
  const zeile = gruppen.getByRole('listitem').filter({ hasText: gruppe });
  await expect(zeile.getByText(person)).toBeVisible();

  await zeile.getByRole('button', { name: 'ändern' }).click();
  await zeile.getByRole('checkbox', { name: person }).uncheck();
  await zeile.getByRole('button', { name: 'Gruppe speichern' }).click();
  await expect(zeile.getByText('Noch niemand')).toBeVisible();

  await zeile.getByRole('button', { name: 'löschen' }).click();
  await expect(zeile).toHaveCount(0);
});
