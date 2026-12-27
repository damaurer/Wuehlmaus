import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Aus einer E-Rechnung liest die App Aussteller, Datum und Ware auch ohne LLM. */
function rechnung(ware: string, nummer: string) {
  const summe = (name: string) => `<cbc:${name} currencyID="EUR">549.00</cbc:${name}>`;
  const firma = (name: string) =>
    `<cac:Party><cac:PartyName><cbc:Name>${name}</cbc:Name></cac:PartyName></cac:Party>`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
  xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
  xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
  <cbc:ID>${nummer}</cbc:ID>
  <cbc:IssueDate>2026-02-16</cbc:IssueDate>
  <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
  <cbc:Note>Auf das Gerät geben wir fünf Jahre Garantie ab Rechnungsdatum.</cbc:Note>
  <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
  <cac:AccountingSupplierParty>${firma('Elektro Beispiel')}</cac:AccountingSupplierParty>
  <cac:AccountingCustomerParty>${firma('Erika Beispiel')}</cac:AccountingCustomerParty>
  <cac:LegalMonetaryTotal>${summe('TaxInclusiveAmount')}${summe('PayableAmount')}</cac:LegalMonetaryTotal>
  <cac:InvoiceLine>
    <cbc:ID>1</cbc:ID>
    <cbc:InvoicedQuantity unitCode="C62">1</cbc:InvoicedQuantity>
    ${summe('LineExtensionAmount')}
    <cac:Item><cbc:Name>${ware}</cbc:Name></cac:Item>
    <cac:Price>${summe('PriceAmount')}</cac:Price>
  </cac:InvoiceLine>
</ubl:Invoice>`;
}

test('Ein Kauf bringt Beleg, Garantie, Anleitung und Reklamation zusammen', async ({ page }, {
  project,
}) => {
  test.setTimeout(150_000);
  const marke = `Schleuderix${project.name[0]}${Date.now()}`;
  const name = `Waschmaschine ${marke}`;
  // Ohne die Marke, sonst gehörte sie sicher dazu.
  const garantiekarte = `Garantiekarte Waschmaschine ${Date.now()}`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('input[multiple]').setInputFiles([
    {
      name: `Rechnung ${marke}.xml`,
      mimeType: 'text/xml',
      buffer: Buffer.from(rechnung(name, `EB-${marke}`)),
    },
    {
      name: `Bedienungsanleitung ${name}.txt`,
      mimeType: 'text/plain',
      buffer: Buffer.from(`Vor dem ersten Waschen alle Transportsicherungen von ${marke} lösen.`),
    },
    {
      name: `${garantiekarte}.txt`,
      mimeType: 'text/plain',
      buffer: Buffer.from(`Diese Karte gut aufheben. ${Date.now()}`),
    },
  ]);
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '3 neue Dokumente',
    { timeout: 30_000 },
  );

  const karte = page.locator('app-kaufkarte').filter({ hasText: marke });
  await expect(async () => {
    await page.goto('/ueberblick/kaeufe?wer=alle');
    await expect(karte).toContainText('Garantie bis 16. Februar 2031', { timeout: 2_000 });
    await expect(karte).toContainText(`Anleitung: Bedienungsanleitung ${name}`, { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await expect(karte.getByRole('heading', { level: 3 })).toHaveText(name);
  await passtInDieBreite(page);

  // Bei der Garantiekarte ist nur das Wort „Waschmaschine“ gleich, das entscheidet ein Mensch.
  const meldung = page.locator('p[tabindex="-1"][role=status]');
  await karte.getByRole('button', { name: `Gehört dazu: ${garantiekarte}` }).click();
  await expect(meldung).toContainText('gehört jetzt zu');
  await expect(meldung).toBeFocused();
  await expect(karte.getByRole('listitem').filter({ hasText: 'Garantiekarte:' })).toBeVisible();

  await page.goto('/assistent');
  await page.getByRole('textbox').fill(`Die ${marke} ist kaputt`);
  await page.getByRole('button', { name: 'Senden' }).click();
  const chat = page.locator('main');
  await expect(chat).toContainText('Garantie: bis 16.02.2031', { timeout: 30_000 });
  await expect(chat).toContainText(`Bedienungsanleitung ${name}`);
  await expect(chat).toContainText('Reklamation:');

  // An der Garantiekarte selbst steht, wozu sie gehört, und von dort geht es zum Beleg.
  await page.goto('/ueberblick/kaeufe?wer=alle');
  await karte.getByRole('link', { name: garantiekarte }).click();
  const abschnitt = page.locator('app-kauf-abschnitt');
  await expect(abschnitt).toContainText(`Gehört zum Kauf ${name}`);
  await abschnitt.getByRole('link', { name }).click();
  await expect(abschnitt).toContainText('Garantie bis 16. Februar 2031');
  await abschnitt.getByRole('button', { name: /^Angaben ändern/ }).click();
  await abschnitt.getByLabel('Garantie bis (freiwillig)').fill('2033-02-16');
  await passtInDieBreite(page);
  await abschnitt.getByRole('button', { name: 'Speichern' }).click();
  await expect(abschnitt).toContainText('Garantie bis 16. Februar 2033, selbst eingetragen');
  await abschnitt.getByRole('button', { name: /^Kein Kauf/ }).click();
  await expect(abschnitt).toContainText('Das ist kein Kauf, das hat jemand so entschieden.');
});
