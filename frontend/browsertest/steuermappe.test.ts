import { readFile } from 'node:fs/promises';
import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

/** So alt sind die Dokumente der anderen Tests nicht. In der Mappe steht deshalb nur, was dieser hineinlegt. */
const JAHR = new Date().getFullYear() - 4;

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Aus einer E-Rechnung liest die App Aussteller, Datum und Betrag auch ohne LLM. */
function rechnung(aussteller: string, betrag: string) {
  const summe = (name: string) => `<cbc:${name} currencyID="EUR">${betrag}</cbc:${name}>`;
  const firma = (name: string) =>
    `<cac:Party><cac:PartyName><cbc:Name>${name}</cbc:Name></cac:PartyName></cac:Party>`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
  xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
  xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
  <cbc:ID>MB-${betrag}</cbc:ID>
  <cbc:IssueDate>${JAHR}-05-14</cbc:IssueDate>
  <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
  <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
  <cac:AccountingSupplierParty>${firma(aussteller)}</cac:AccountingSupplierParty>
  <cac:AccountingCustomerParty>${firma('Erika Beispiel')}</cac:AccountingCustomerParty>
  <cac:LegalMonetaryTotal>${summe('TaxInclusiveAmount')}${summe('PayableAmount')}</cac:LegalMonetaryTotal>
</ubl:Invoice>`;
}

test('Belege sammeln sich von selbst und ergeben ein Paket', async ({ page }, { project }) => {
  test.setTimeout(150_000);
  const zeichen = `${project.name[0]}${Date.now()}`;
  const mappe = `/ueberblick/steuermappe?wer=alle&jahr=${JAHR}`;
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await page.locator('input[multiple]').setInputFiles(
    ['480.00', '119.50'].map((betrag) => ({
      name: `Malerarbeiten ${zeichen} ${betrag.split('.')[0]}.xml`,
      mimeType: 'text/xml',
      buffer: Buffer.from(rechnung(`Malerbetrieb ${zeichen}`, betrag)),
    })),
  );
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    '2 neue Dokumente',
    { timeout: 30_000 },
  );

  const thema = page.locator('app-steuermappe details').filter({ hasText: 'Handwerker' });
  await expect(async () => {
    await page.goto(mappe);
    await expect(thema.locator('summary')).toContainText('599,50', { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await thema.locator('summary').click();
  await expect(thema.locator('li')).toHaveCount(2);
  await passtInDieBreite(page);

  const meldung = page.locator('p[tabindex="-1"][role=status]');
  await thema
    .locator('li')
    .filter({ hasText: '119,50' })
    .getByRole('button', { name: /^Gehört nicht dazu/ })
    .click();
  await expect(meldung).toContainText('gehört nicht dazu, das ist vermerkt');
  await expect(meldung).toBeFocused();
  await expect(thema.locator('summary')).toContainText('480,00');

  await page.getByRole('button', { name: /^Ausgeschlossene zeigen/ }).click();
  await page
    .locator('app-steuermappe li')
    .filter({ hasText: zeichen })
    .filter({ hasText: '119,50' })
    .getByRole('button', { name: /^Aufnehmen/ })
    .click();
  await expect(meldung).toContainText('ist jetzt in der Mappe');
  await expect(thema.locator('summary')).toContainText('599,50');

  const [paket] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('link', { name: 'Alles als Paket' }).click(),
  ]);
  expect(paket.suggestedFilename()).toBe(`Steuermappe ${JAHR}.zip`);
  // Die Namen stehen auch in einem ZIP im Klartext.
  const inhalt = await readFile(await paket.path(), 'utf8');
  expect(inhalt).toContain('Inhaltsverzeichnis.pdf');
  expect(inhalt).toContain('/002 ');

  await page.goto('/assistent');
  await page.getByRole('textbox').fill(`Zeig mir die Steuermappe ${JAHR}`);
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.locator('main')).toContainText('599,50', { timeout: 30_000 });

  // Am Dokument selbst geht es auch. Danach ist die Mappe leer, der Test läuft noch einmal am Handy.
  for (const betrag of ['480,00', '119,50']) {
    await page.goto(mappe);
    await thema.locator('summary').click();
    await thema.locator('li').filter({ hasText: betrag }).getByRole('link').first().click();
    const abschnitt = page.locator('app-steuer-abschnitt');
    await expect(abschnitt).toContainText(`In der Steuermappe ${JAHR}`);
    await expect(abschnitt).toContainText(betrag);
    await abschnitt.getByRole('button', { name: 'Angaben ändern' }).click();
    await expect(abschnitt.locator('select')).toHaveValue('HANDWERKER');
    await passtInDieBreite(page);
    await abschnitt.getByRole('button', { name: 'Gehört nicht dazu' }).click();
    await expect(abschnitt).toContainText('Gehört nicht in die Steuermappe');
  }
});
