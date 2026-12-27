import { type Page, expect, test } from '@playwright/test';

/** In einem Ordner liegen die Dokumente seit `eingang.test.ts`. */
async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('für einen Ordner lässt sich festlegen, wer sich kümmert', async ({ page }) => {
  await page.goto('/assistent');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('textarea').fill('Wofür bin ich verantwortlich?');
  await page.locator('main form button').last().click();
  await page.getByRole('link', { name: 'Verantwortliche öffnen' }).last().click();
  await expect(page.getByRole('heading', { name: 'Verantwortliche', level: 1 })).toBeFocused();

  const ordner = page.locator('section').filter({ hasText: 'Ordner wählen' });
  await ordner.getByLabel('Ordner wählen').selectOption('Gemeinsam');
  await expect(ordner.getByText('Wer kümmert sich um Gemeinsam?')).toBeVisible();
  await ordner.getByRole('checkbox', { name: 'Prüfung', exact: true }).check();
  await passtInDieBreite(page);
  await ordner.getByRole('button', { name: 'Speichern' }).click();
  await expect(page.getByText('Gespeichert. Es gilt ab sofort.')).toBeFocused();
  const regel = ordner.getByRole('listitem').filter({ hasText: 'Gemeinsam' });
  await expect(regel).toContainText('Kümmert sich: Prüfung');
  await passtInDieBreite(page);

  // Darunter gilt sie auch, bis dort eine eigene steht.
  const darunter = page.getByText('Bisher gilt hier, was für Gemeinsam festgelegt ist: Prüfung');
  const eintraege = await ordner.getByRole('option', { name: /^Gemeinsam \/ / }).allTextContents();
  await ordner.getByLabel('Ordner wählen').selectOption(eintraege[0].trim());
  await expect(darunter).toBeVisible();

  // Ohne Regel kümmern sich wieder alle. Das erwarten auch die übrigen Tests.
  await regel.getByRole('button', { name: 'Ändern, wer sich um Gemeinsam kümmert' }).click();
  await regel.getByRole('checkbox', { name: 'Prüfung', exact: true }).uncheck();
  await regel.getByRole('button', { name: 'Speichern' }).click();
  await expect(page.getByText('Gespeichert. Es gilt ab sofort.')).toBeFocused();
  await expect(regel).toHaveCount(0);
});
