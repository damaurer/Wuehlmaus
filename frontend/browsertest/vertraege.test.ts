import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Läuft in einem Jahr ab, zu kündigen ist drei Monate vorher. Das findet die App ohne LLM. */
function vertrag(nummer: string) {
  const jahr = new Date().getFullYear();
  return `Netz Beispiel GmbH
Vertrag über einen Internetanschluss

Vertragsnummer: ${nummer}
Vertragsbeginn: 01.01.${jahr}
Der Vertrag hat eine Mindestlaufzeit von 24 Monaten.
Er verlängert sich danach um jeweils 12 Monate, wenn er nicht mit einer Frist von 3 Monaten zum Ende der
Laufzeit gekündigt wird.
Der monatliche Preis beträgt 39,95 EUR.
`;
}

test('ein Vertrag steht mit Kosten und Kündigungstag in der Übersicht', async ({ page }, {
  project,
}) => {
  test.setTimeout(90_000);
  const zeichen = `${project.name[0]}${Date.now()}`;
  const name = `Anschluss ${zeichen}`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page
    .locator('input[multiple]')
    .setInputFiles([
      { name: `${name}.txt`, mimeType: 'text/plain', buffer: Buffer.from(vertrag(`N-${zeichen}`)) },
    ]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '1 neues Dokument.',
    { timeout: 30_000 },
  );

  const eintrag = page.locator('main li').filter({ hasText: zeichen });
  // Gelesen wird im Hintergrund.
  await expect(async () => {
    await page.goto('/ueberblick/vertraege');
    await expect(eintrag).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  const ende = new Date().getFullYear() + 1;
  await expect(eintrag).toContainText(`Kündigen bis spätestens 30. September ${ende}`);
  await expect(eintrag).toContainText('39,95 € im Monat');
  await passtInDieBreite(page);

  await eintrag.getByRole('link').click();
  await expect(page.locator('main dl')).toContainText('3 Monate zum Ende der Laufzeit');
  await page.getByRole('button', { name: 'Als Frist übernehmen' }).click();
  await expect(page.getByText('Der Kündigungstag steht jetzt unter den Fristen')).toBeVisible();

  await page.getByRole('button', { name: 'Angaben ändern' }).click();
  await passtInDieBreite(page);
  const umbenannt = `Internet ${zeichen}`;
  await page.getByLabel('Name', { exact: true }).fill(umbenannt);
  await page.getByLabel('Betrag in Euro').fill('45,00');
  await page.getByRole('button', { name: 'Speichern' }).click();
  await expect(page.getByRole('heading', { name: umbenannt, level: 1 })).toBeVisible();
  await expect(page.locator('main dl')).toContainText('45,00 € im Monat');

  await page.goto('/ueberblick/fristen');
  const frist = page.locator('app-fristenliste li').filter({ hasText: zeichen });
  await expect(frist).toContainText(`30. September ${ende}`);

  // Am Dokument steht, wozu es gehört.
  await page.goto('/ueberblick/vertraege');
  await eintrag.getByRole('link').click();
  await page.locator('main .dokumente a').click();
  await expect(page.locator('app-vertrag-abschnitt')).toContainText(`Gehört zu ${umbenannt}.`);

  // Nichts davon soll in den Listen anderer Tests stehen.
  await page.getByRole('button', { name: 'Zuordnung ändern' }).click();
  await page.locator('app-vertrag-abschnitt select').selectOption('KEINER');
  await page.locator('app-vertrag-abschnitt button[type=submit]').click();
  await expect(page.locator('app-vertrag-abschnitt')).toContainText('Gehört zu keinem Vertrag.');
  await page.goto('/ueberblick/fristen');
  await expect(frist).toHaveCount(0);
});

test('ein Vertrag ohne Dokument lässt sich von Hand anlegen', async ({ page }, { project }) => {
  const name = `Verein ${project.name} ${Date.now()}`;
  await page.goto('/ueberblick/vertraege');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.getByRole('link', { name: 'Vertrag von Hand anlegen' }).click();
  await page.getByLabel('Name', { exact: true }).fill(name);
  await page.getByLabel('Betrag in Euro').fill('60');
  await page.getByLabel('Wie oft').selectOption({ label: 'im Vierteljahr' });
  await passtInDieBreite(page);
  await page.getByRole('button', { name: 'Speichern' }).click();
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
  await expect(page.locator('main')).toContainText('Es fehlt: Kündigungsfrist');

  await page.getByRole('link', { name: 'Zurück zu den Verträgen' }).click();
  const eintrag = page.locator('main li').filter({ hasText: name });
  await expect(eintrag).toContainText('20,00 € im Monat');
  await eintrag.getByRole('link').click();
  await page.getByRole('button', { name: 'Das ist kein Vertrag' }).click();
  await expect(page.getByRole('heading', { name: 'Verträge', level: 1 })).toBeVisible();
  await expect(eintrag).toHaveCount(0);
});
