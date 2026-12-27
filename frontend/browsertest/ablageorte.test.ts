import { type Page, expect, test } from '@playwright/test';

/** Konto und Dokumente legt `deploy/pruefung/betrieb.sh` an. */
async function lege(page: Page, name: string, art: string) {
  await page.getByLabel('Name', { exact: true }).fill(name);
  await expect(page.getByLabel('Was ist das?').locator('option:checked')).toHaveText(art);
  await page.getByRole('button', { name: 'Ablageort speichern' }).click();
  await expect(page.getByText(`„${name}“ ist angelegt.`)).toBeFocused();
}

async function frage(page: Page, text: string) {
  await page.goto('/assistent');
  await page.locator('textarea').fill(text);
  await page.locator('main form button').last().click();
}

test('Orte anlegen, das Original dort bestätigen und im Chat danach fragen', async ({ page }, {
  project,
}) => {
  const haus = `Haus ${project.name}-${Date.now()}`;
  const pfad = `${haus} › Arbeitszimmer › Schrank 2 › Ordner 5`;

  // Der Weg dorthin führt auch über den Chat.
  await page.goto('/assistent');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('textarea').fill('Lege einen neuen Schrank an');
  await page.locator('main form button').last().click();
  await page.getByRole('link', { name: 'Ablageorte öffnen' }).last().click();
  await expect(page.getByRole('heading', { name: 'Ablageorte', level: 1 })).toBeVisible();

  await page.getByRole('button', { name: 'Ablageort anlegen' }).click();
  await lege(page, haus, 'Haus oder Wohnung');
  let eltern = haus;
  for (const [name, art] of [
    ['Arbeitszimmer', 'Raum'],
    ['Schrank 2', 'Schrank oder Regal'],
    ['Ordner 5', 'Ordner'],
  ] as const) {
    const zeile = page.getByRole('listitem').filter({ hasText: haus });
    await zeile.getByRole('button', { name: eltern }).first().click();
    await page.getByRole('button', { name: `In ${eltern} anlegen` }).click();
    await lege(page, name, art);
    eltern = name;
  }

  await page.goto('/dokumente?wer=alle&frage=Gebührenbescheid');
  await page
    .getByRole('listitem')
    .filter({ hasText: 'Bescheid.pdf' })
    .getByRole('link', { name: 'Bescheid' })
    .click();
  const original = page.locator('app-original-abschnitt');
  await original.getByRole('button', { name: /^Ablageort (angeben|ändern)$/ }).click();
  await original
    .getByLabel('Ablageort', { exact: true })
    .selectOption(`Ordner 5, Schrank 2, Arbeitszimmer, ${haus}`);
  await original.getByRole('button', { name: 'Speichern' }).click();
  await expect(original.getByText(pfad)).toBeVisible();
  await expect(original.getByText(/Bestätigt von .+ am \d/)).toBeVisible();
  await expect(page.locator('app-verlaufsliste').getByText(pfad)).toBeVisible();
  const nummer = /\d+/.exec(new URL(page.url()).pathname)![0];

  await frage(page, `Wo liegt das Original von Dokument ${nummer}?`);
  await expect(page.getByText(`liegt hier: ${pfad}.`)).toBeVisible();
  await expect(page.locator('app-dokumentkarte').getByText(pfad)).toBeVisible();

  // Solange dort etwas liegt, fragt die App vor dem Entfernen nach.
  await page.goto('/ablageorte');
  const zeile = page.getByRole('listitem').filter({ hasText: haus });
  await zeile.getByRole('button', { name: 'Ordner 5' }).click();
  await zeile.getByRole('button', { name: 'Ordner 5 entfernen' }).click();
  await expect(zeile.getByText('noch das Original eines Dokuments')).toBeVisible();
  await zeile.getByRole('button', { name: 'Abbrechen' }).click();
  await expect(zeile.getByRole('button', { name: 'Trotzdem entfernen' })).toHaveCount(0);
});
