import { readFile } from 'node:fs/promises';
import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

/** So weit weg, dass die App die Frist als neu meldet und nicht schon an ihr Ende erinnert. */
const TAGE = 30;

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Aus einer E-Rechnung liest die App die Frist auch ohne LLM. */
function rechnung(nummer: string) {
  const tag = (abstand: number) =>
    new Date(Date.now() + abstand * 86_400_000).toISOString().slice(0, 10);
  const betrag = (name: string, wert: string) =>
    `<cbc:${name} currencyID="EUR">${wert}</cbc:${name}>`;
  const firma = (name: string) =>
    `<cac:Party><cac:PartyName><cbc:Name>${name}</cbc:Name></cac:PartyName></cac:Party>`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
  xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
  xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
  <cbc:ID>${nummer}</cbc:ID>
  <cbc:IssueDate>${tag(0)}</cbc:IssueDate>
  <cbc:DueDate>${tag(TAGE)}</cbc:DueDate>
  <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
  <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
  <cac:AccountingSupplierParty>${firma('Fahrradladen Beispiel')}</cac:AccountingSupplierParty>
  <cac:AccountingCustomerParty>${firma('Erika Beispiel')}</cac:AccountingCustomerParty>
  <cac:LegalMonetaryTotal>${betrag('TaxInclusiveAmount', '89.50')}${betrag('PayableAmount', '89.50')}</cac:LegalMonetaryTotal>
</ubl:Invoice>`;
}

/** Mit eigenem Text, also wohl elektronisch bekommen. Das Datum findet die App ohne LLM. */
function bescheid(nummer: string) {
  const [jahr, monat, tag] = new Date().toISOString().slice(0, 10).split('-');
  return `Finanzamt Musterhausen
Musterhausen, den ${tag}.${monat}.${jahr}

Bescheid für 2025 über Einkommensteuer
Zeichen ${nummer}

Gegen diesen Bescheid können Sie Einspruch einlegen. Er ist beim Finanzamt Musterhausen einzureichen.
Die Frist für die Einlegung des Einspruchs beträgt einen Monat.
`;
}

test('eine Rechnung steht mit Frist und Betrag im Überblick', async ({ page }, { project }) => {
  test.setTimeout(90_000);
  const name = `Fahrrad ${project.name} ${Date.now()}`;
  const steuer = name.replace('Fahrrad', 'Steuer');
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('input[multiple]').setInputFiles([
    { name: `${name}.xml`, mimeType: 'text/xml', buffer: Buffer.from(rechnung(name)) },
    { name: `${steuer}.txt`, mimeType: 'text/plain', buffer: Buffer.from(bescheid(steuer)) },
  ]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '2 neue Dokumente.',
    { timeout: 30_000 },
  );

  await page.getByRole('link', { name: 'Überblick' }).click();
  await expect(page.getByRole('heading', { name: 'Überblick', level: 1 })).toBeFocused();
  const eintrag = page.locator('app-fristenliste li').filter({ hasText: name });
  // Gelesen wird im Hintergrund.
  await expect(async () => {
    await page.reload();
    await expect(eintrag).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await expect(eintrag).toContainText('Zahlbar bis · 89,50');
  await passtInDieBreite(page);

  // Den Titel kann die Einordnung ändern, ein neuer Bescheid von heute ist es in jedem Fall.
  const einspruch = page
    .locator('app-fristenliste li')
    .filter({ hasText: 'Einspruch' })
    .filter({ has: page.locator('app-einspruch') })
    .last();
  await expect(async () => {
    await page.goto('/ueberblick/fristen');
    await expect(einspruch).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await expect(einspruch).toContainText('Keine Rechtsauskunft');
  await einspruch.getByRole('button', { name: /^Elektronisch bekommen/ }).click();
  await passtInDieBreite(page);
  await page.goto('/ueberblick');

  // Am PC stehen die Ablageorte schon im Menü.
  await expect(page.locator('main').getByRole('link', { name: 'Ablageorte' })).toBeVisible({
    visible: project.name === 'Handy',
  });

  await page
    .locator('main')
    .getByRole('link', { name: /^Rechnungen/ })
    .click();
  await expect(page.getByRole('heading', { name: 'Rechnungen', level: 1 })).toBeFocused();
  await expect(eintrag).toContainText('89,50');
  await passtInDieBreite(page);

  // Die Meldung führt genau zu dem, was neu ist, und ist danach weg. Andere Tests erwarten sie nicht.
  const meldung = page.getByRole('link', { name: 'In den Kalender übernehmen?' });
  await meldung.click();
  await expect(page.getByRole('heading', { name: 'Fristen', level: 1 })).toBeFocused();
  await expect(meldung).toHaveCount(0);
  const [datei] = await Promise.all([
    page.waitForEvent('download'),
    eintrag.getByRole('link', { name: 'In den Kalender' }).click(),
  ]);
  expect(datei.suggestedFilename()).toBe('Frist.ics');
  const inhalt = await readFile(await datei.path(), 'utf8');
  const [tag] = new Date(Date.now() + TAGE * 86_400_000).toISOString().split('T');
  expect(inhalt).toContain(`DTSTART;VALUE=DATE:${tag.replaceAll('-', '')}`);
  expect(inhalt).toContain('TRIGGER:-PT63H');
  await passtInDieBreite(page);

  await eintrag.getByRole('button', { name: 'Erledigt' }).click();
  await expect(eintrag).toHaveCount(0);
  await page.getByRole('button', { name: 'Rückgängig' }).click();
  await expect(eintrag).toBeVisible();

  await eintrag.getByRole('link', { name, exact: true }).click();
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Welche Rechnungen sind noch offen?');
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.locator('main a[href="/ueberblick/rechnungen"]').last()).toBeVisible();
  await expect(page.locator('main')).toContainText(name);
});
