import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

/** Vor so vielen Tagen kam eine. Vor rund 80 Tagen fehlt sie, die nächste ist erst in zehn Tagen zu erwarten. */
const VOR_TAGEN = [20, 50, 110, 141, 171];

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

const tag = (vorTagen: number) =>
  new Date(Date.now() - vorTagen * 86_400_000).toISOString().slice(0, 10);

/**
 * Aus einer E-Rechnung liest die App Aussteller und Datum auch ohne LLM. Ein Zahlungstag fehlt absichtlich, spätere Tests
 * zählen offene Rechnungen.
 */
function rechnung(aussteller: string, vorTagen: number) {
  const betrag = (name: string) => `<cbc:${name} currencyID="EUR">24.90</cbc:${name}>`;
  const firma = (name: string) =>
    `<cac:Party><cac:PartyName><cbc:Name>${name}</cbc:Name></cac:PartyName></cac:Party>`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
  xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
  xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
  <cbc:ID>TB-${tag(vorTagen)}</cbc:ID>
  <cbc:IssueDate>${tag(vorTagen)}</cbc:IssueDate>
  <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
  <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
  <cac:AccountingSupplierParty>${firma(aussteller)}</cac:AccountingSupplierParty>
  <cac:AccountingCustomerParty>${firma('Erika Beispiel')}</cac:AccountingCustomerParty>
  <cac:LegalMonetaryTotal>${betrag('TaxInclusiveAmount')}${betrag('PayableAmount')}</cac:LegalMonetaryTotal>
</ubl:Invoice>`;
}

test('genau die fehlende Rechnung einer Reihe wird gemeldet', async ({ page }, { project }) => {
  test.setTimeout(150_000);
  const zeichen = `${project.name[0]}${Date.now()}`;
  const aussteller = `Telefon ${zeichen}`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('input[multiple]').setInputFiles(
    VOR_TAGEN.map((vorTagen) => ({
      name: `Telefon ${zeichen} ${tag(vorTagen)}.xml`,
      mimeType: 'text/xml',
      buffer: Buffer.from(rechnung(aussteller, vorTagen)),
    })),
  );
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    `${VOR_TAGEN.length} neue Dokumente`,
    { timeout: 30_000 },
  );

  // Nur die eigene Zeile, nicht die Tage darin
  const reihe = page
    .locator('app-regelmaessig li:has(> .was)')
    .filter({ hasText: new RegExp(zeichen, 'i') });
  await expect(async () => {
    await page.goto('/ueberblick/regelmaessig?wer=alle');
    await expect(reihe).toContainText('Fehlt: etwa vom', { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await expect(reihe).toContainText('Kommt jeden Monat');
  await expect(reihe.locator('.fehlt')).toHaveCount(1);
  await passtInDieBreite(page);

  const meldung = page.locator('p[tabindex="-1"][role=status]');
  await reihe.getByRole('button', { name: 'Darauf achten', exact: false }).first().click();
  await expect(meldung).toContainText('Die Wühlmaus achtet jetzt darauf');
  await expect(meldung).toBeFocused();
  await expect(reihe.locator('.fehlt')).toHaveCount(1);
  await passtInDieBreite(page);

  await page.goto('/assistent');
  await page.getByRole('textbox').fill('Welche Dokumente fehlen?');
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.locator('main')).toContainText(new RegExp(zeichen, 'i'), { timeout: 30_000 });

  await page.goto('/ueberblick/regelmaessig?wer=alle');
  await reihe.getByRole('button', { name: 'Fehlt nicht' }).click();
  await expect(meldung).toContainText('das ist vermerkt');
  await expect(reihe.locator('.fehlt')).toHaveCount(0);
  await reihe.getByText('Eines gab es nicht').click();
  await reihe.getByRole('button', { name: 'Fehlt doch' }).click();
  await expect(reihe.locator('.fehlt')).toHaveCount(1);

  await reihe.getByRole('button', { name: 'Kommt nicht mehr' }).click();
  await expect(reihe).toHaveCount(0);
  await page.reload();
  await page.getByRole('button', { name: 'Abgeschaltete zeigen' }).click();
  await expect(reihe).toHaveCount(1);
  await expect(reihe.locator('.fehlt')).toHaveCount(0);
  await passtInDieBreite(page);
});
