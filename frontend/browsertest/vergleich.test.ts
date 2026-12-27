import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

/** Die letzte ganze Abrechnung ist die des vorigen Jahres. */
const JAHR = new Date().getFullYear() - 1;

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/**
 * Den Absender kennt die App ohne LLM nur aus einer E-Rechnung. Ein Zahlungstag fehlt absichtlich, spätere Tests zählen
 * offene Rechnungen.
 */
function abrechnung(aussteller: string, jahr: number, beginn: string, betrag: string) {
  const geld = (name: string) => `<cbc:${name} currencyID="EUR">${betrag}</cbc:${name}>`;
  const firma = (name: string) =>
    `<cac:Party><cac:PartyName><cbc:Name>${name}</cbc:Name></cac:PartyName></cac:Party>`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
  xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
  xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
  <cbc:ID>TB-${jahr}</cbc:ID>
  <cbc:IssueDate>${jahr + 1}-01-02</cbc:IssueDate>
  <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
  <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
  <cac:InvoicePeriod><cbc:StartDate>${jahr}-${beginn}</cbc:StartDate><cbc:EndDate>${jahr}-12-31</cbc:EndDate></cac:InvoicePeriod>
  <cac:AccountingSupplierParty>${firma(aussteller)}</cac:AccountingSupplierParty>
  <cac:AccountingCustomerParty>${firma('Erika Beispiel')}</cac:AccountingCustomerParty>
  <cac:LegalMonetaryTotal>${geld('TaxInclusiveAmount')}${geld('PayableAmount')}</cac:LegalMonetaryTotal>
</ubl:Invoice>`;
}

test('eine Abrechnung zeigt die Abweichung zum Vorjahr mit beiden Fundstellen', async ({ page }, {
  project,
}) => {
  test.setTimeout(150_000);
  const zeichen = `${project.name[0]}${Date.now()}`;
  const waerme = `Wärme ${zeichen}`;
  const wasser = `Wasser ${zeichen}`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  const dateien = [
    [`${waerme} vorher`, abrechnung(waerme, JAHR - 1, '01-01', '1000.00')],
    [`${waerme} neu`, abrechnung(waerme, JAHR, '01-01', '1300.00')],
    [`${wasser} vorher`, abrechnung(wasser, JAHR - 1, '07-01', '100.00')],
    [`${wasser} neu`, abrechnung(wasser, JAHR, '01-01', '300.00')],
  ];
  await page.locator('input[multiple]').setInputFiles(
    dateien.map(([name, inhalt]) => ({
      name: `${name}.xml`,
      mimeType: 'text/xml',
      buffer: Buffer.from(inhalt),
    })),
  );
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    `${dateien.length} neue Dokumente`,
    { timeout: 30_000 },
  );

  const eintrag = (name: string) =>
    page.locator('app-vergleich li:has(app-abrechnungsvergleich)').filter({ hasText: name });
  await expect(async () => {
    await page.goto('/ueberblick/vergleich?wer=alle');
    await expect(eintrag(waerme)).toContainText('30 % mehr', { timeout: 2_000 });
    await expect(eintrag(wasser)).toContainText('Verschieden lange Zeiträume', { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await expect(eintrag(waerme)).toContainText('Fällt auf');
  await expect(eintrag(wasser)).not.toContainText('Fällt auf');
  await passtInDieBreite(page);

  // Beide Beträge führen an die Stelle, an der sie stehen.
  await eintrag(waerme)
    .getByRole('link', { name: /1\.000,00/ })
    .first()
    .click();
  await expect(page).toHaveURL(/\/dokumente\/\d+\?seite=1&stelle=\d+-\d+/);
  await expect(page.getByRole('heading', { level: 1 })).toContainText('vorher');
  await page.goBack();
  await eintrag(waerme)
    .getByRole('link', { name: /1\.300,00/ })
    .first()
    .click();
  await expect(page.getByRole('heading', { level: 1 })).toContainText('neu');
  await expect(page.locator('app-vergleich-abschnitt')).toContainText('30 % mehr');
  await passtInDieBreite(page);

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Was ist teurer geworden?');
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.locator('main')).toContainText('30 % mehr', { timeout: 30_000 });
});
