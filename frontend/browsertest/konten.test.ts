import { type Page, expect, test } from '@playwright/test';

const PASSWORT = 'nur-fuer-die-pruefung';

/** Aus Beispielen der Deutschen Bundesbank, das Konto gibt es nicht. */
const IBAN = 'DE89370400440532013000';
const BETRAG = '73.20';

const tag = (abstand: number) =>
  new Date(Date.now() + abstand * 86_400_000).toISOString().slice(0, 10);

async function passtInDieBreite(page: Page) {
  const zuBreit = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(zuBreit).toBeLessThanOrEqual(0);
}

/** Aus einer E-Rechnung liest die App Betrag, Konto und Rechnungsnummer auch ohne LLM. */
function rechnung(nummer: string) {
  const betrag = (name: string) => `<cbc:${name} currencyID="EUR">${BETRAG}</cbc:${name}>`;
  const firma = (name: string) =>
    `<cac:Party><cac:PartyName><cbc:Name>${name}</cbc:Name></cac:PartyName></cac:Party>`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
  xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
  xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
  <cbc:ID>${nummer}</cbc:ID>
  <cbc:IssueDate>${tag(-1)}</cbc:IssueDate>
  <cbc:DueDate>${tag(5)}</cbc:DueDate>
  <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
  <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
  <cac:AccountingSupplierParty>${firma('Gartenbau Beispiel')}</cac:AccountingSupplierParty>
  <cac:AccountingCustomerParty>${firma('Erika Beispiel')}</cac:AccountingCustomerParty>
  <cac:PaymentMeans><cbc:PaymentMeansCode>58</cbc:PaymentMeansCode>
    <cac:PayeeFinancialAccount><cbc:ID>${IBAN}</cbc:ID></cac:PayeeFinancialAccount></cac:PaymentMeans>
  <cac:LegalMonetaryTotal>${betrag('TaxInclusiveAmount')}${betrag('PayableAmount')}</cac:LegalMonetaryTotal>
</ubl:Invoice>`;
}

/** Ein Kontoauszug, wie ihn jede Bank anbietet, mit einer einzigen Überweisung. */
function camt(empfaenger: string, zweck: string) {
  return `<?xml version="1.0" encoding="UTF-8"?>
<Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt>
<GrpHdr><MsgId>1</MsgId></GrpHdr>
<Stmt><Id>1</Id><Acct><Id><IBAN>DE02120300000000202051</IBAN></Id><Ccy>EUR</Ccy></Acct>
<Ntry><Amt Ccy="EUR">${BETRAG}</Amt><CdtDbtInd>DBIT</CdtDbtInd><Sts><Cd>BOOK</Cd></Sts>
<BookgDt><Dt>${tag(0)}</Dt></BookgDt><NtryDtls><TxDtls>
<RltdPties><Cdtr><Pty><Nm>${empfaenger}</Nm></Pty></Cdtr>
<CdtrAcct><Id><IBAN>${IBAN}</IBAN></Id></CdtrAcct></RltdPties>
<RmtInf><Ustrd>${zweck}</Ustrd></RmtInf></TxDtls></NtryDtls></Ntry>
</Stmt></BkToCstmrStmt></Document>`;
}

async function ladeHoch(page: Page, ...dateien: [name: string, inhalt: string][]) {
  await page.goto('/eingang');
  await page.locator('input[multiple]').setInputFiles(
    dateien.map(([name, inhalt]) => ({
      name,
      mimeType: name.endsWith('.csv') ? 'text/csv' : 'text/xml',
      buffer: Buffer.from(inhalt),
    })),
  );
  await expect(page.getByRole('group', { name: 'Dateien hochladen' })).toContainText(
    /\d neue(s Dokument| Dokumente)/,
    { timeout: 30_000 },
  );
}

test('ein Kontoexport hakt genau die bezahlte Rechnung ab', async ({ page }, { project }) => {
  test.setTimeout(150_000);
  const zeichen = `${project.name[0]}${Date.now()}`;
  const [bezahlte, offene] = [`GB-${zeichen}-1`, `GB-${zeichen}-2`];
  await page.goto('/eingang');
  await page.getByLabel('Anmeldename').fill('pruefung');
  await page.getByRole('textbox', { name: 'Passwort' }).fill(PASSWORT);
  await page.getByRole('button', { name: 'Anmelden' }).click();
  await expect(page.locator('input[multiple]')).toBeAttached();

  // Gleicher Betrag, gleiches Konto. Nur die Rechnungsnummer sagt, welche bezahlt ist.
  await ladeHoch(
    page,
    [`${bezahlte}.xml`, rechnung(bezahlte)],
    [`${offene}.xml`, rechnung(offene)],
  );
  const offen = page.locator('app-fristenliste li').filter({ hasText: zeichen });
  await expect(async () => {
    await page.goto('/ueberblick/rechnungen');
    await expect(offen).toHaveCount(2, { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });

  const empfaenger = `Gartenbau ${zeichen}`;
  await ladeHoch(page, [`Umsätze ${zeichen}.xml`, camt(empfaenger, `Rechnung ${bezahlte} danke`)]);
  await expect(async () => {
    await page.goto('/ueberblick/rechnungen');
    await expect(offen).toHaveCount(1, { timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await expect(offen).toContainText(offene);
  await passtInDieBreite(page);

  await page.goto('/ueberblick/rechnungen?erledigt=true');
  const erledigt = page.locator('app-fristenliste li').filter({ hasText: bezahlte });
  await expect(erledigt).toContainText('Als bezahlt gekennzeichnet am');

  // Eine neue Bank: Die Spalten muss jemand zuordnen.
  const csv = `Buchungstag;Betrag;Wer ${zeichen};Wofür
${tag(0).split('-').reverse().join('.')};-1.012,40;Stadtwerke ${zeichen};Abschlag
${tag(0).split('-').reverse().join('.')};20,00;Stadtwerke ${zeichen};Guthaben
`;
  await ladeHoch(page, [`Konto ${zeichen}.csv`, csv]);
  const wartet = page.locator('main .hinweis a').filter({ hasText: zeichen });
  await expect(async () => {
    await page.goto('/ueberblick/konten');
    await expect(wartet).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 60_000 });
  await passtInDieBreite(page);
  await wartet.click();
  const abschnitt = page.locator('app-kontoexport-abschnitt');
  await abschnitt.getByLabel('Tag der Buchung').selectOption('0');
  await abschnitt.getByLabel('Betrag', { exact: true }).selectOption('1');
  await abschnitt.getByLabel('Empfänger oder Auftraggeber', { exact: true }).selectOption('2');
  await abschnitt.getByLabel('Verwendungszweck', { exact: true }).selectOption('3');
  await expect(abschnitt.locator('.umsatz').first()).toContainText('-1.012,40 €');
  await expect(abschnitt.locator('.umsatz').first()).toContainText(`Stadtwerke ${zeichen}`);
  await passtInDieBreite(page);
  await abschnitt.getByRole('button', { name: 'Für diese Bank speichern' }).click();
  await expect(abschnitt).toContainText('2 Buchungen vom');

  await abschnitt.getByRole('link', { name: 'Kontobewegungen' }).click();
  await expect(page.getByRole('heading', { name: 'Kontobewegungen', level: 1 })).toBeFocused();
  await page.getByLabel('An wen oder von wem?').fill(`stadtwerke ${zeichen}`);
  await page.getByLabel('Jahr').selectOption(tag(0).slice(0, 4));
  await page.getByRole('button', { name: 'Suchen' }).click();
  await expect(page.locator('main dl')).toContainText('Bezahlt mit 1 Buchung1.012,40 €');
  await expect(page.locator('main .buchung')).toHaveCount(2);
  await passtInDieBreite(page);

  await page.goto('/assistent');
  await page
    .getByRole('textbox')
    .fill(`Was habe ich ${tag(0).slice(0, 4)} an die Stadtwerke ${zeichen} gezahlt?`);
  await page.getByRole('button', { name: 'Senden' }).click();
  await expect(page.locator('main')).toContainText('1.012,40 €');

  // Spätere Tests zählen, was noch offen ist.
  await page.goto('/ueberblick/rechnungen');
  await offen.getByRole('button', { name: 'Bezahlt' }).click();
  await expect(offen).toHaveCount(0);
});
