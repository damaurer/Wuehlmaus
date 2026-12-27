import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

test('Die Notfallmappe entsteht aus den eigenen Dokumenten', async ({ page }, { project }) => {
  test.setTimeout(150_000);
  const titel = `Vorsorgevollmacht ${project.name[0]}${Date.now()}`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('input[multiple]').setInputFiles({
    name: `${titel}.txt`,
    mimeType: 'text/plain',
    buffer: Buffer.from(`Vorsorgevollmacht\n\nHiermit bevollmächtige ich Lina Beispiel.\n${titel}`),
  });
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    'neues Dokument',
    { timeout: 30_000 },
  );

  await page.goto('/ueberblick');
  await page.getByRole('link', { name: /^Notfallmappe/ }).click();
  await expect(page.getByRole('link', { name: 'Mappe als PDF' })).toHaveCount(0);
  const zugangsdaten = page.getByLabel('Wo liegen deine Zugangsdaten?');
  await zugangsdaten.fill('Mein Passwort: Maus2026');
  await page.getByRole('button', { name: 'Einrichten' }).click();
  await expect(page.getByRole('alert')).toContainText(['sieht nach einem Passwort']);
  await zugangsdaten.fill('Notizbuch im Schreibtisch');
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Einrichten' }).click();
  const meldung = page.locator('p[tabindex="-1"][role=status]');
  await expect(meldung).toBeFocused();

  const zeile = page.locator('app-notfallmappe li').filter({ hasText: titel });
  await expect(async () => {
    await page.goto('/ueberblick/notfallmappe');
    await expect(zeile).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  // Solange es nicht eingeordnet ist, sehen es nicht alle. Dann kommt es nur mit eigenem Knopf hinein.
  const kopie = zeile.getByRole('checkbox', { name: /^Kopie beilegen/ });
  const trotzdem = zeile.getByRole('button', { name: /^Trotz Beschränkung aufnehmen/ });
  await expect(kopie.or(trotzdem)).toBeVisible();
  if (await trotzdem.isVisible()) {
    await trotzdem.click();
    await expect(meldung).toContainText('ist jetzt in der Mappe');
  }
  await kopie.click();
  await expect(meldung).toContainText('liegt jetzt eine Kopie bei');
  await expect(kopie).toBeChecked();
  await passtInDieBreite(page);

  const [mappe] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('link', { name: 'Mappe als PDF' }).click(),
  ]);
  expect(mappe.suggestedFilename()).toBe('Notfallmappe.pdf');

  // Kommt sie zurück, wird daraus kein Dokument, das alle sehen.
  await page.goto('/eingang');
  await page.locator('input[multiple]').setInputFiles(await mappe.path());
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    'Notfallmappe',
    { timeout: 30_000 },
  );

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Was steht in meiner Notfallmappe?');
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.locator('main')).toContainText('In deiner Notfallmappe stehen', {
    timeout: 30_000,
  });

  await page.goto('/ueberblick/notfallmappe');
  await zeile.getByRole('link', { name: titel }).first().click();
  const abschnitt = page.locator('app-notfall-abschnitt');
  await expect(abschnitt).toContainText('In deiner Notfallmappe unter „Vollmachten');
  await expect(abschnitt).toContainText('Eine Kopie liegt bei.');
  await abschnitt.getByRole('button', { name: 'Nicht in die Mappe' }).click();
  await expect(abschnitt).toContainText('Soll nicht in deine Notfallmappe');
  await passtInDieBreite(page);
  await abschnitt.getByRole('button', { name: /aufnehmen$/i }).click();
  await expect(abschnitt).toContainText('In deiner Notfallmappe');

  // Der Test läuft noch einmal am Handy.
  await page.goto('/ueberblick/notfallmappe');
  await page.getByRole('button', { name: 'Mappe auflösen' }).click();
  await page.getByRole('button', { name: 'Ja, auflösen' }).click();
  await expect(meldung).toContainText('ist aufgelöst');
  await expect(page.getByRole('button', { name: 'Einrichten' })).toBeVisible();
});
