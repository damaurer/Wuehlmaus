import { expect, test } from '@playwright/test';

/**
 * Braucht je Breite zwei gescheiterte Aufträge der Art `abschnitte_bilden` zu Dokumenten, die es nicht gibt.
 * `deploy/pruefung/betrieb.sh` legt sie an, mit einem Dateinamen im gespeicherten Fehler.
 */
test('gescheiterte Aufgaben ansehen, wiederholen und verwerfen', async ({ page }) => {
  await page.goto('/einstellungen');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.locator('input[name=passwort]').fill('nur-fuer-die-pruefung');
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.getByRole('link', { name: 'Gescheiterte Aufgaben ansehen' }).click();
  await expect(page).toHaveURL(/\/einstellungen\/aufgaben$/);

  const aufgaben = page
    .getByRole('listitem')
    .filter({ has: page.getByRole('heading', { name: 'Text für die Suche aufteilen' }) });
  await expect(aufgaben.first()).toBeVisible();
  const vorher = await aufgaben.count();
  await expect(aufgaben.first()).toContainText('Es war kein Speicherplatz mehr frei.');
  await expect(aufgaben.first()).toContainText('nach 5 Versuchen');
  await expect(page.locator('main')).not.toContainText('Geheim');

  // Was gelungen ist, verschwindet, ohne dass jemand neu lädt.
  await aufgaben
    .first()
    .getByRole('button', { name: /^Wiederholen/ })
    .dblclick();
  await expect(page.getByText('1 Aufgabe beginnt von vorn.')).toBeVisible();
  await expect(aufgaben).toHaveCount(vorher - 1, { timeout: 20_000 });

  await aufgaben
    .first()
    .getByRole('button', { name: /^Verwerfen/ })
    .click();
  const frage = page.getByRole('group', { name: 'Verwerfen' });
  await expect(frage).toBeFocused();
  await frage.getByRole('button', { name: 'Verwerfen' }).click();
  await expect(page.getByText('Verworfen: Text für die Suche aufteilen.')).toBeVisible();
  await expect(aufgaben).toHaveCount(vorher - 2);
});
