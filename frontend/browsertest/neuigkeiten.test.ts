import { type Page, expect, test } from '@playwright/test';

/** Das Dokument hat `eingang.test.ts` vorher schon verschoben. */
const PASSWORT = 'nur-fuer-die-pruefung';

async function meldeAn(page: Page, anmeldename: string, passwort: string) {
  await page.getByLabel('Anmeldename').fill(anmeldename);
  await page.getByRole('textbox', { name: 'Passwort' }).fill(passwort);
  await page.getByRole('button', { name: 'Anmelden' }).click();
}

test('wer ein Dokument bekommt, erfährt das beim Öffnen der App genau einmal', async ({
  page,
  browser,
}, { project }) => {
  const titel = `Scan ${project.name}`;
  const person = `neu-${project.name.toLowerCase()}-${Date.now()}`;
  await page.goto('/einstellungen');
  await meldeAn(page, 'pruefung', PASSWORT);
  const personen = page.locator('app-personen');
  await personen.getByRole('button', { name: 'Person anlegen' }).click();
  await personen.getByLabel('Name', { exact: true }).fill(person);
  await personen.getByLabel('Anmeldename').fill(person);
  await personen.locator('input[name=passwort]').fill('vorlaeufig-fuer-die-pruefung');
  await personen.getByRole('button', { name: 'Konto anlegen' }).click();
  await expect(personen.getByText(`${person} kann sich jetzt anmelden`)).toBeVisible();

  const context = await browser.newContext({
    locale: 'de-DE',
    baseURL: project.use.baseURL,
    viewport: page.viewportSize(),
  });
  const andere = await context.newPage();
  const neuigkeiten = andere.getByRole('list', { name: 'Neuigkeiten' });
  await andere.goto('/dokumente?wer=alle');
  await meldeAn(andere, person, 'vorlaeufig-fuer-die-pruefung');
  await andere.locator('input[name=bisher]').fill('vorlaeufig-fuer-die-pruefung');
  await andere.locator('input[name=neu]').fill(PASSWORT);
  await andere.locator('button[type=submit]').first().click();
  await expect(andere.getByRole('link', { name: titel })).toBeVisible();
  // Was es schon vor dem Konto gab, ist nicht neu.
  await expect(neuigkeiten).toHaveCount(0);

  await page.goto('/dokumente?wer=alle&frage=Laubbläser');
  await page.getByRole('link', { name: titel }).click();
  const einordnung = page.locator('app-einordnung-abschnitt');
  // Als gemeinsames gehörte es der neuen Person schon mit, erst danach ist es neu für sie.
  for (const besitzer of ['Prüfung', person]) {
    await einordnung.getByRole('button', { name: 'Anderen Ordner wählen' }).click();
    await einordnung.getByRole('combobox', { name: 'Besitzer' }).selectOption(besitzer);
    await einordnung.getByRole('button', { name: 'Verschieben' }).click();
    await expect(einordnung).toContainText(`${besitzer} / `);
  }

  await andere.goto('/assistent');
  await expect(neuigkeiten.getByRole('link')).toHaveText(
    '1 neues Dokument seit deinem letzten Besuch.',
  );
  const zuBreit = await andere.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);

  await neuigkeiten.getByRole('link').click();
  await expect(andere.getByRole('heading', { name: 'Dokumente', level: 1 })).toBeFocused();
  await expect(andere.getByText('Neu für dich seit')).toBeVisible();
  await expect(andere.locator('main li')).toHaveCount(1);
  await expect(andere.locator('main li')).toContainText(titel);
  await expect(neuigkeiten).toHaveCount(0);

  // Die Liste bleibt beim Neuladen, die Meldung nicht.
  await andere.reload();
  await expect(andere.locator('main li')).toHaveCount(1);
  await expect(neuigkeiten).toHaveCount(0);
  await context.close();
});
