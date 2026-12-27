import { type Browser, type Page, expect, test } from '@playwright/test';
import { PROBESPRACHEN } from '../src/sprachen/probesprachen';

/**
 * Jede Ansicht in den beiden erfundenen Sprachen aus `src/sprachen/probesprachen.ts`: eine rund 40 Prozent
 * länger als Deutsch, eine von rechts nach links. Das Konto selbst behält keine Sprache, sonst wären die
 * übrigen Tests nicht mehr auf Deutsch.
 */
const PASSWORT = 'nur-fuer-die-pruefung';
const hinweis = async (code: string) => {
  const { default: texte } = await PROBESPRACHEN.find((eine) => eine.code === code)!.laden();
  return texte['sprache.kiHinweis']!;
};

async function meldeAn(page: Page, anmeldename: string, passwort = PASSWORT) {
  await page.locator('input[name=anmeldename]').fill(anmeldename);
  await page.locator('input[name=passwort]').fill(passwort);
  await page.locator('button[type=submit]').click();
}

/** Nichts ragt seitlich hinaus, weder die Seite noch etwas zum Bedienen oder eine Überschrift. */
async function istBenutzbar(page: Page, code: string, richtung: string) {
  await expect(page.locator('html')).toHaveAttribute('lang', code);
  await expect(page.locator('html')).toHaveAttribute('dir', richtung);
  await expect(page.locator('main h1')).toBeVisible();
  const abgeschnitten = () =>
    page.evaluate(() => {
      const breite = document.documentElement.clientWidth;
      const sichtbar = [
        ...document.querySelectorAll<HTMLElement>(
          'main :is(a, button, input, select, h1, h2, h3, p, label), app-neuigkeiten :is(a, button), nav a, main code',
        ),
      ].filter((e) => e.checkVisibility({ visibilityProperty: true }) && !e.closest('.schicht'));
      const hinaus = sichtbar.filter((e) => {
        const { left, right } = e.getBoundingClientRect();
        return (
          left < -1 ||
          right > breite + 1 ||
          (e.matches('button, a') && e.scrollWidth > e.clientWidth + 1 && e.clientWidth > 0)
        );
      });
      const zuBreit = document.documentElement.scrollWidth > breite ? ['Seite'] : [];
      return [...zuBreit, ...hinaus.map((e) => `${e.tagName} ${e.textContent?.trim()}`)];
    });
  await expect.poll(abgeschnitten).toEqual([]);
}

/** Das Menü für die übrigen Bereiche gibt es nur in Handybreite, daneben steht sonst der Hinweis. */
async function hinweisImMenue(page: Page, hinweis: string) {
  const menue = page.locator('app-weitere-bereiche button');
  if (await menue.isVisible()) {
    await menue.click();
    await expect(page.getByRole('menuitem').filter({ hasText: hinweis })).toBeInViewport({
      ratio: 1,
    });
    await page.keyboard.press('Escape');
  } else {
    await expect(page.locator('header app-ki-hinweis')).toHaveText(hinweis);
  }
}

async function stelleWebsuche(page: Page, method: 'PUT' | 'DELETE') {
  const cookies = await page.context().cookies();
  const antwort = await page.request.fetch('/api/websuche', {
    method,
    data: { anbieter: 'SEARXNG', adresse: 'http://localhost:1', bestaetigt: false },
    headers: { 'X-XSRF-TOKEN': cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '' },
  });
  expect(antwort.status()).toBe(204);
}

async function seiteFuer(browser: Browser, locale: string, vorlage: Page) {
  const context = await browser.newContext({
    locale,
    baseURL: test.info().project.use.baseURL,
    viewport: vorlage.viewportSize(),
  });
  return context.newPage();
}

for (const { code, richtung = 'ltr' } of PROBESPRACHEN) {
  test.describe(code, () => {
    test.use({ locale: code });

    test(`jede Ansicht ist benutzbar: ${code}`, async ({ page }) => {
      // Ein Durchgang durch die ganze App: Bei GitHub dauert er 18 bis 29 Sekunden, die üblichen 30 reichen nicht immer.
      test.setTimeout(90_000);
      await page.goto('/assistent');
      await istBenutzbar(page, code, richtung);
      await expect(page.locator('main app-ki-hinweis')).toHaveText(await hinweis(code));
      await page.locator('summary').click();
      await expect(page.locator('main code')).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await meldeAn(page, 'pruefung');
      await expect(page.locator('textarea')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await hinweisImMenue(page, await hinweis(code));

      await page.locator('textarea').fill('Wo sind die Einstellungen?');
      await page.locator('main form button').last().click();
      await expect(page.locator('main a[href="/einstellungen"]')).toBeVisible();
      // Die Antwort der App steht in der gewählten Sprache da, die Frage so, wie sie geschrieben wurde.
      await expect(page.getByText('Wo sind die Einstellungen?').last()).toBeVisible();
      await expect(page.getByText('Einstellungen öffnen')).toHaveCount(0);
      await istBenutzbar(page, code, richtung);

      await page.locator('textarea').fill('Benenne „Bescheid“ in Müllgebühren um');
      await page.locator('main form button').last().click();
      const karte = page.locator('app-aktionskarte');
      await expect(karte.getByText('Müllgebühren')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await karte.getByRole('button').last().click();
      await expect(karte.getByRole('button')).toHaveCount(0);

      // Hier antwortet nichts, gesucht wird also nicht wirklich.
      await stelleWebsuche(page, 'PUT');
      await page.route('**/api/websuche/karten/*/suche', (route) =>
        route.fulfill({
          json: [
            {
              titel: 'Grundstücksverkehrsgenehmigungszuständigkeit',
              adresse: 'https://verwaltungsvorschriften.landesverwaltung.example/a',
              auszug: 'Zuständig ist die Gemeinde.',
            },
          ],
        }),
      );
      await page.locator('textarea').fill('Suche im Web nach Müllgebühren DE02120300000000202051');
      await page.locator('main form button').last().click();
      const websuche = page.locator('app-websuchkarte');
      await websuche.locator('input[type=checkbox]').check();
      await istBenutzbar(page, code, richtung);
      await websuche.locator('button').click();
      await expect(websuche.locator('li a')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await stelleWebsuche(page, 'DELETE');

      for (const adresse of ['/dokumente?wer=alle', '/dokumente?wer=alle&frage=Gebührenbescheid']) {
        await page.goto(adresse);
        await expect(page.locator('main li h2').first()).toBeVisible();
        await istBenutzbar(page, code, richtung);
      }
      await page.locator('main li').filter({ hasText: 'Bescheid.pdf' }).locator('h2 a').click();
      await expect(page.locator('.wort').first()).toBeInViewport();
      await istBenutzbar(page, code, richtung);
      const zugriff = page.locator('app-beschraenkung-abschnitt');
      await zugriff.locator('button').click();
      await zugriff.locator('input[type=radio]').last().check();
      await expect(zugriff.locator('.vorschau p').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.route('**/api/dokumente/*/kontoexport', (route) =>
        route.fulfill({
          json: {
            lage: 'ZUORDNUNG_FEHLT',
            spalten: [
              'Buchungstag',
              'Betrag',
              'Begünstigter/Zahlungspflichtiger',
              'Verwendungszweck',
            ],
            beispiele: [
              ['09.03.2026', '-1.234,50', 'Autohaus Beispiel GmbH', 'Rechnung 2026-12345'],
            ],
            wahl: { tag: 0, betrag: 1, name: 2, zweck: [3] },
          },
        }),
      );
      await page.route('**/api/dokumente/*/kontoexport/vorschau', (route) =>
        route.fulfill({
          json: {
            anzahl: 1234,
            uebersprungen: 12,
            umsaetze: [
              {
                tag: '2026-03-09',
                betrag: -1234.5,
                waehrung: 'EUR',
                name: 'Autohaus Beispiel GmbH',
                zweck: 'Rechnungsnummer 2026-000123456789-Reifenwechsel',
              },
            ],
          },
        }),
      );
      await page.reload();
      const kontoexport = page.locator('app-kontoexport-abschnitt');
      await expect(kontoexport.locator('.umsatz')).toBeVisible();
      await kontoexport.locator('summary').click();
      await expect(kontoexport.locator('select')).toHaveCount(11);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();
      await page.reload();
      const original = page.locator('app-original-abschnitt');
      await original.locator('button').first().click();
      await expect(original.locator('form input').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/dokumente/notiz');
      await page.locator('main textarea').fill('Der Ersatzschlüssel hängt im Keller.');
      await istBenutzbar(page, code, richtung);
      await page.locator('main button[type=submit]').click();
      const notiz = page.locator('app-notiz-abschnitt');
      await notiz.locator('button').first().click();
      await expect(notiz.locator('textarea')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await notiz.locator('button').last().click();
      await notiz.locator('button').last().click();
      await expect(notiz.locator('button')).toHaveCount(1);
      await istBenutzbar(page, code, richtung);
      await page.goto('/dokumente/papierkorb');
      await page.locator('main li button').last().click();
      await expect(page.locator('main li [role=group]')).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/ablageorte');
      await page.locator('main button:not(header button)').last().click();
      await page.locator('main input[name=name]').fill(`Haus ${code} ${Date.now()}`);
      await page.locator('main button[type=submit]').click();
      await page.locator('main button.ort').last().click();
      await page.locator('main .knoepfe button').first().click();
      await expect(page.locator('main li form')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      const papierregeln = page.locator('app-papierregeln-abschnitt');
      await papierregeln.locator('button[aria-expanded]').click();
      await expect(papierregeln.locator('form select').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);
      const zumInhalt = page.locator('main .knoepfe a').first();
      const inhalt = (await zumInhalt.getAttribute('href'))!;
      await page.locator('main header button').click();
      await expect(page.locator('app-etikett-leser input')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.goto('/ablageorte/etiketten');
      await page.locator('main li input').first().check();
      await expect(page.locator('main a[download]')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.goto(inhalt);
      await expect(page.locator('main section h2').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.goto('/eingang/abheften');
      await expect(page.locator('main a[href="/ablageorte"], main section').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/quellen');
      await expect(page.locator('main li h2').first()).toBeVisible();
      await page.locator('main button').last().click();
      await page.locator('main input[type=radio]').last().check();
      await expect(page.locator('app-quellordner li button').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.goto('/quellen');
      // Bis die Postfächer geladen sind, steht hier nur der Knopf für einen Ordner.
      await expect(page.locator('main ul ~ button')).toHaveCount(2);
      await page.locator('main ul ~ button').first().click();
      await page.locator('app-postfach-formular input[type=checkbox]').check();
      await expect(page.locator('app-postfach-formular select')).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.route('**/api/postfaecher', (route) =>
        route.fulfill({
          json: {
            moeglich: true,
            postfaecher: ['q1', 'q2'].map((id) => ({
              id,
              adresse: `${id}@example.org`,
              senden: true,
              aeltere: { bis: '2024-03-09T10:00:00Z', gesehen: 3400, gesamt: 10000, dokumente: 12 },
            })),
          },
        }),
      );
      await page.route('**/api/postfaecher/q1/*', (route) => {
        const adresse = 'neues@example.com';
        const email = { absender: `Laden <${adresse}>`, betreff: 'Nur heute', grund: 'NEWSLETTER' };
        return route.fulfill({
          json: route.request().url().endsWith('/absender')
            ? [{ id: 'r', adresse: 'bank@example.com', einlesen: true }]
            : {
                emails: [
                  { ...email, id: 'a', adresse },
                  { ...email, id: 'b', wunsch: 'NICHT_GEFUNDEN' },
                ],
                weitere: true,
              },
        });
      });
      await page.goto('/quellen/uebersprungen');
      // Diesen Knopf gibt es erst mit der Liste der Absender, die manchmal nach den E-Mails kommt.
      await page.locator('main li button[aria-expanded]').first().click();
      await expect(page.locator('main li [role=group]')).toBeVisible();
      await istBenutzbar(page, code, richtung);

      const email = {
        id: 'k',
        postfach: 'q1',
        absender: 'q1@example.org',
        empfaenger: 'eine.ziemlich.lange.adresse.im.verein@example.com',
        betreff: 'Mietvertrag',
        am: '2026-03-09T10:00:00Z',
        zustand: 'UNKLAR',
      };
      await page.route('**/api/versand', (route) =>
        route.fulfill({ json: [{ ...email, anhaenge: 2 }] }),
      );
      await page.route('**/api/versand/k', (route) =>
        route.fulfill({
          json: {
            ...email,
            zustand: 'OFFEN',
            text: 'Hallo Max,\nanbei der Vertrag.',
            anhaenge: [
              {
                dokument: 1,
                name: 'Mietvertrag_mit_allen_Anlagen_2026.pdf',
                groesse: 9e6,
                unterschrieben: false,
              },
              {
                dokument: 1,
                fassung: 'f',
                name: 'Betreuungsantrag_fuer_das_Jahr_2026 unterschrieben.pdf',
                groesse: 9e6,
                unterschrieben: true,
              },
            ],
            warnungen: [
              { schluessel: 'versand.warnung.beschraenkt', werte: { titel: 'Mietvertrag' } },
            ],
            erlaubt: true,
            pruefwert: 'x',
            kopie: false,
            wirdGesucht: false,
          },
        }),
      );
      await page.goto('/versand');
      await expect(page.locator('main li a')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.locator('main li a').click();
      await expect(page.locator('main section ul li')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.locator('main .knoepfe button').nth(1).click();
      await expect(page.locator('main select option')).toHaveCount(2);
      await istBenutzbar(page, code, richtung);

      await page.route('**/api/emails/k/antwort', (route) =>
        route.fulfill({
          json: {
            email: 'k',
            postfach: 'q1',
            postfachAdresse: 'q1@example.org',
            senden: true,
            empfaenger: email.empfaenger,
            betreff: 'Re: Mietvertrag',
            absender: 'Hausverwaltung',
            text: 'Wann passt es?',
          },
        }),
      );
      await page.route('**/api/emails/k/entwurf', (route) =>
        route.fulfill({
          json: {
            zustand: 'FERTIG',
            text: 'Der Termin passt.',
            ergaenzungen: [{ satz: 'Der Termin passt.', herkunft: 'E_MAIL' }],
          },
        }),
      );
      await page.goto('/versand/antwort?email=k');
      await page.locator('#auftrag').fill('Es passt');
      await page.locator('main section > button').click();
      await expect(page.locator('main section ul li')).toBeVisible();
      await page.locator('main summary').click();
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      const frist = (art: string, tage: number) => ({
        tag: '2026-03-09',
        tage,
        art,
        dokument: { id: 'd', nummer: 1, titel: 'Reifenwechsel', besitzer: [], gemeinsam: true },
        angabe: {
          id: art,
          dokument: 1,
          art: 'FRIST',
          bezeichnung: 'Zahlbar bis',
          wert: '09.03.2026',
          pruefung: 'OFFEN',
          vomBild: true,
          personen: [],
          gemeinsam: true,
          seite: 1,
          anfang: 0,
          ende: 5,
        },
      });
      const einspruch = {
        ...frist('EINSPRUCH', 20),
        rechenweg: {
          bescheid: '2026-02-05',
          elektronisch: true,
          bekanntgabe: '2026-02-09',
          kalendertag: '2026-03-02',
          zweifel: ['UNGEPRUEFT', 'MEHRERE_TAGE', 'BEREITSTELLUNG_FEHLT', 'BUNDESLAND_FEHLT'],
          rechtsstand: '2026-12-25',
        },
      };
      const fristen = {
        anzahl: 9,
        fristen: [frist('ZAHLUNG', -2), frist('KUENDIGUNG', 3), einspruch],
      };
      const bereiche = ['RECHNUNGEN', 'KONTEN', 'VERTRAEGE', 'ABHEFTEN'].map((art) => ({
        art,
        anzahl: 2,
      }));
      await page.route('**/api/ueberblick?*', (route) =>
        route.fulfill({ json: { fristen, bereiche } }),
      );
      await page.route('**/api/fristen?*', (route) => route.fulfill({ json: fristen }));
      const buchung = {
        vorgang: 'v',
        tag: '2026-03-09',
        betrag: -1234.5,
        waehrung: 'EUR',
        name: 'Autohaus Beispiel GmbH',
        iban: 'DE02120300000000202051',
        zweck: 'Rechnungsnummer 2026-000123456789-Reifenwechsel',
      };
      await page.route('**/api/kontobewegungen/vorschlaege?*', (route) =>
        route.fulfill({ json: [{ rechnung: { nummer: 1, titel: 'Reifenwechsel' }, buchung }] }),
      );
      const termin = { ...frist('TERMIN', 4), uhrzeit: '19:30' };
      await page.route('**/api/kalender?*', (route) =>
        route.fulfill({
          json: [...fristen.fristen, termin].map((eine) => ({ ...eine, tag: '2026-03-10' })),
        }),
      );
      await page.goto('/ueberblick/kalender?wer=alle&monat=2026-03&tag=2026-03-10');
      await expect(page.locator('app-fristenliste > ul > li')).toHaveCount(4);
      await istBenutzbar(page, code, richtung);
      for (const adresse of ['', '/fristen', '/rechnungen']) {
        await page.goto(`/ueberblick${adresse}?wer=alle`);
        await expect(page.locator('app-fristenliste > ul > li')).toHaveCount(3);
        // Der Ausschnitt lädt erst, wenn seine Stelle zu sehen ist. Am Handy liegt sie weiter unten.
        await page.locator('app-fristenliste .knoepfe').first().scrollIntoViewIfNeeded();
        await expect(page.locator('app-fristenliste app-faktkarte').first()).toBeVisible();
        await page.locator('app-einspruch > button').click();
        await expect(page.locator('app-einspruch input[type=date]')).toBeVisible();
        await istBenutzbar(page, code, richtung);
      }
      await page.unrouteAll();

      const dokument = { id: 'd', nummer: 1, titel: 'Internet', besitzer: [], gemeinsam: true };
      const stelle = { seite: 1, anfang: 0, ende: 5 };
      const zahlung = {
        dokument,
        empfaenger: { wert: 'Autohaus Beispiel GmbH', stelle, weitere: [] },
        iban: {
          wert: 'DE02120300000000202051',
          stelle,
          frage: 'NEUES_KONTO',
          weitere: ['DE89370400440532013000'],
        },
        betrag: { wert: '1234.50', stelle, frage: 'RATEN', weitere: [] },
        zweck: { wert: '', frage: 'FEHLT', weitere: [] },
        konto: { art: 'ABWEICHEND', bisher: 'DE89370400440532013000', dokument },
        abbuchung: true,
        bestaetigt: { person: 'Erika', am: '2026-12-20' },
        frist: fristen.fristen.find(({ art }) => art === 'ZAHLUNG'),
        code: { seite: 45, pfad: 'M4 4h7v1h-7z' },
      };
      await page.route('**/api/dokumente/1/zahlung', (route) => route.fulfill({ json: zahlung }));
      await page.route('**/api/dokumente/1/buchungen', (route) =>
        route.fulfill({ json: { zugeordnet: [buchung], vorschlaege: [buchung] } }),
      );
      await page.goto('/ueberblick/rechnungen/1');
      await expect(page.locator('svg.code')).toBeVisible();
      await page.locator('main button[aria-expanded]').click();
      await expect(page.locator('main form input')).toHaveCount(5);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      const exportstand = { dokument, anzahl: 1234, von: '2026-01-02', bis: '2026-12-20' };
      await page.route('**/api/kontobewegungen?*', (route) =>
        route.fulfill({
          json: {
            von: '2026-01-02',
            bis: '2026-12-20',
            anzahl: 1234,
            buchungen: [buchung, { ...buchung, vorgang: 'w', betrag: 12, waehrung: 'CHF' }],
            summen: ['EUR', 'CHF'].map((waehrung) => ({
              waehrung,
              ausgaben: 123456.78,
              anzahlAusgaben: 1200,
              einnahmen: 1234.5,
              anzahlEinnahmen: 34,
            })),
            exporte: [
              { ...exportstand, zustand: 'ZUORDNUNG_FEHLT' },
              { ...exportstand, dokument: { ...dokument, nummer: 2 }, zustand: 'GELESEN' },
            ],
          },
        }),
      );
      await page.goto('/ueberblick/konten?wer=alle');
      await expect(page.locator('main .buchung')).toHaveCount(2);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      const vertrag = {
        dokument: { ...dokument, erstelltAm: '2026-01-02T10:00:00Z' },
        name: 'Internet',
        zustand: 'LAEUFT',
        kosten: { betrag: 1119.85, takt: 'VIER_WOCHEN' },
        imMonat: 1213.17,
        beginn: '2025-03-01',
        verlaengerung: 12,
        frist: {
          anzahl: 6,
          einheit: 'WOCHEN',
          zeitpunkt: 'TERMIN',
          termine: [
            { monat: 1, tag: 31 },
            { monat: 7, tag: 31 },
          ],
        },
        kuendigung: {
          bis: '2026-06-19',
          tage: 12,
          endet: '2026-07-31',
          jederzeit: false,
          laufzeitAngenommen: true,
          ungeprueft: true,
        },
        fehlt: ['KOSTEN', 'BEGINN', 'LAUFZEIT', 'VERLAENGERUNG', 'FRIST'],
        alsFrist: true,
        dokumente: 2,
      };
      const summen = {
        haushalt: 1213.17,
        personen: [{ person: 'Erika', imMonat: 1213.17 }],
        ohneKosten: 2,
      };
      await page.route('**/api/vertraege?*', (route) =>
        route.fulfill({
          json: {
            laufend: [vertrag, { ...vertrag, kuendigung: undefined }],
            beendet: [{ ...vertrag, zustand: 'VERMUTLICH_BEENDET' }],
            summen,
          },
        }),
      );
      await page.route('**/api/vertraege/1', (route) =>
        route.fulfill({
          json: {
            vertrag,
            herkunft: [
              { feld: 'KOSTEN', anfang: 0, ende: 0, ungeprueft: false },
              { feld: 'FRIST', dokument: 1, seite: 1, anfang: 0, ende: 5, ungeprueft: true },
            ],
            dokumente: [
              { dokument: vertrag.dokument, haupt: true },
              { dokument: { ...vertrag.dokument, nummer: 2 }, haupt: false },
            ],
          },
        }),
      );
      await page.goto('/ueberblick/vertraege?wer=alle');
      await page.locator('main button[aria-expanded]').click();
      await expect(page.locator('main li')).toHaveCount(3);
      await istBenutzbar(page, code, richtung);
      await page.goto('/ueberblick/vertraege/1');
      await page.locator('main button[aria-expanded]').click();
      await expect(page.locator('app-vertragsfelder select')).toHaveCount(3);
      await istBenutzbar(page, code, richtung);
      const erwartung = {
        dokument: vertrag.dokument,
        art: 'Kontoauszug',
        absender: 'Bank Beispiel',
        nummer: '3000',
        rhythmus: 'QUARTAL',
        zustand: 'ERWARTET',
        dokumente: 9,
        letztes: '2026-09-30',
        fehlt: ['2026-06-30', '2026-03-31'],
        entfallen: ['2025-12-31'],
        naechstes: '2026-12-30',
      };
      const erwartungen = [
        erwartung,
        { ...erwartung, rhythmus: 'JAHR', zustand: 'VORSCHLAG', fehlt: [], entfallen: [] },
        { ...erwartung, rhythmus: 'HALBJAHR', zustand: 'AUS', fehlt: [], naechstes: undefined },
      ].map((eine, i) => ({ ...eine, dokument: { ...eine.dokument, nummer: i + 1 } }));
      await page.route('**/api/erwartungen?*', (route) => route.fulfill({ json: erwartungen }));
      await page.goto('/ueberblick/regelmaessig?wer=alle');
      await page.locator('main button[aria-expanded]').click();
      await expect(page.locator('app-regelmaessig .was')).toHaveCount(3);
      await page.locator('main summary').first().click();
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();
      // Alles, was auffallen kann, samt langen Bezeichnungen
      const fundstelle = { dokument: 1, seite: 1, anfang: 0, ende: 5, wert: 1301.39 };
      const wert = {
        name: 'Heizung und Warmwasserbereitung',
        einheit: 'EUR',
        jetzt: fundstelle,
        vorher: { ...fundstelle, dokument: 2, wert: 1001.15 },
        prozent: 30,
        hauptwert: false,
        auffaellig: true,
      };
      const abrechnung = {
        dokument: vertrag.dokument,
        vorgaenger: { ...vertrag.dokument, nummer: 2 },
        zeitraum: { von: '2025-01-01', bis: '2025-12-31', tage: 365 },
        zeitraumVorher: { von: '2024-01-01', bis: '2024-12-31', tage: 366 },
        verschiedenLang: false,
        werte: [wert, { ...wert, name: 'Summe', prozent: -12, hauptwert: true }],
        abgelesen: true,
        auffaellig: true,
      };
      const preis = {
        dokument: vertrag.dokument,
        name: 'Internet',
        quelle: 'SCHREIBEN',
        seit: '2026-10-05',
        vorher: { ...fundstelle, wert: 39.95 },
        jetzt: { ...fundstelle, wert: 44.95 },
        takt: 'MONAT',
        prozent: 13,
        kuendbarBis: '2027-01-31',
        abgelesen: true,
      };
      const vergleiche = {
        abrechnungen: [
          abrechnung,
          {
            ...abrechnung,
            dokument: { ...vertrag.dokument, nummer: 3 },
            zeitraumVorher: { von: '2024-07-01', bis: '2024-12-31', tage: 184 },
            verschiedenLang: true,
          },
        ],
        preise: [
          preis,
          { ...preis, dokument: { ...vertrag.dokument, nummer: 4 }, quelle: 'BUCHUNGEN' },
        ],
      };
      await page.route('**/api/vergleiche?*', (route) => route.fulfill({ json: vergleiche }));
      await page.goto('/ueberblick/vergleich?wer=alle');
      await expect(page.locator('app-abrechnungsvergleich')).toHaveCount(2);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();
      // Ein Beleg in jedem Zustand und mit jedem Hinweis
      const beleg = {
        dokument: erwartung.dokument,
        thema: 'HANDWERKER',
        betrag: 480,
        abgelesen: true,
        doppelt: 2,
      };
      const steuerbelege = (['GESAMMELT', 'VORGESCHLAGEN', 'AUSGESCHLOSSEN'] as const).map(
        (zustand, i) => ({ ...beleg, zustand, dokument: { ...beleg.dokument, nummer: i + 1 } }),
      );
      await page.route('**/api/steuermappe?*', (route) =>
        route.fulfill({
          json: {
            jahr: 2025,
            jahre: [2025, 2024],
            themen: [{ thema: 'HANDWERKER', summe: 480, ohneBetrag: 1, belege: [steuerbelege[0]] }],
            vorschlaege: [steuerbelege[1]],
            ausgeschlossene: [steuerbelege[2]],
            fehlende: [{ dokument: beleg.dokument, absender: 'Beispielversicherung' }],
          },
        }),
      );
      await page.goto('/ueberblick/steuermappe?wer=alle');
      await page.locator('app-steuermappe summary').click();
      await page.locator('app-steuermappe details button[aria-expanded]').click();
      await expect(page.locator('app-belegformular select')).toHaveCount(1);
      await page.locator('app-steuermappe button[aria-expanded]').last().click();
      await expect(page.locator('app-steuermappe .beleg')).toHaveCount(3);
      await istBenutzbar(page, code, richtung);
      // Ein Kauf mit jedem Hinweis und einer ohne alles
      const fund = {
        art: 'GARANTIE',
        bis: '2027-02-16',
        beginn: 'UNGENANNT',
        abgelaufen: false,
        nummer: 1,
        titel: beleg.dokument.titel,
        seite: 1,
        wortlaut: 'Drei Jahre Garantie',
        vomBild: true,
      };
      const unterlage = { dokument: { ...beleg.dokument, nummer: 8 }, art: 'ANLEITUNG' };
      const kauf = {
        beleg: beleg.dokument,
        name: 'Waschmaschine',
        weitere: ['Trockner'],
        gekauftAm: '2024-02-16',
        angaben: {},
        garantie: {
          eingetragenAbgelaufen: false,
          funde: [fund, { ...fund, art: 'GEWAEHRLEISTUNG', bis: undefined, monate: 24 }],
        },
        unterlagen: [unterlage],
        vorschlaege: [{ ...unterlage, dokument: { ...beleg.dokument, nummer: 9 } }],
        reklamierbar: true,
      };
      await page.route('**/api/kaeufe?*', (route) =>
        route.fulfill({
          json: [
            kauf,
            {
              ...kauf,
              beleg: { ...beleg.dokument, nummer: 10 },
              gekauftAm: undefined,
              garantie: { eingetragenAbgelaufen: false, funde: [] },
              unterlagen: [],
              vorschlaege: [],
              reklamierbar: false,
            },
          ],
        }),
      );
      await page.goto('/ueberblick/kaeufe?wer=alle');
      await expect(page.locator('app-kaufkarte')).toHaveCount(2);
      await page.locator('app-kaufkarte button[aria-expanded]').first().click();
      await expect(page.locator('app-kaufformular')).toHaveCount(1);
      await istBenutzbar(page, code, richtung);
      const notfall = {
        dokument: {
          ...beleg.dokument,
          original: { zustand: 'VORGESCHLAGEN', fragen: false, ort: ['Büro'], ortEntfernt: false },
        },
        name: beleg.dokument.titel,
        thema: 'VOLLMACHTEN',
        zustand: 'GESAMMELT',
        beschraenkt: false,
        kopie: true,
        neueres: 5,
      };
      await page.route('**/api/notfallmappe', (route) =>
        route.fulfill({
          json: {
            mappe: {
              eingerichtet: true,
              zugangsdaten: 'Notizbuch im Schreibtisch',
              hinweise: 'Zuerst Lina anrufen',
              haushalt: true,
              angaben: [{ art: 'GEBURTSDATUM', wert: '03.05.1980', ungeprueft: true }],
              themen: [{ thema: 'VOLLMACHTEN', eintraege: [notfall] }],
              vorschlaege: [{ ...notfall, zustand: 'VORGESCHLAGEN' }],
              zurueckgehaltene: [{ ...notfall, zustand: 'ZURUECKGEHALTEN', beschraenkt: true }],
              ausgeschlossene: [{ ...notfall, zustand: 'AUSGESCHLOSSEN' }],
            },
            imHaushalt: ['Erika', 'Max'],
          },
        }),
      );
      await page.goto('/ueberblick/notfallmappe');
      const klappen = page.locator('app-notfallmappe button[aria-expanded]');
      await klappen.first().click();
      await klappen.last().click();
      await expect(page.locator('app-notfallmappe li')).toHaveCount(4);
      await istBenutzbar(page, code, richtung);
      await page.locator('app-notfallmappe section button').first().click();
      await expect(page.locator('app-notfallangaben textarea')).toHaveCount(2);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();
      const empfaenger = {
        schluessel: 'a',
        name: 'Stadtwerke Musterstadt',
        stand: 'OFFEN',
        sicher: true,
        dokument: 7,
        gruende: [
          { art: 'VERTRAG', titel: 'Strom', dokument: 7, vermutlichBeendet: true },
          {
            art: 'ZAHLUNG',
            titel: 'Stadtwerke',
            tag: '2026-12-01',
            betrag: 50,
            waehrung: 'EUR',
            vermutlichBeendet: false,
          },
        ],
      };
      await page.route('**/api/mitteilungen', (route) =>
        route.fulfill({
          json: {
            wechsel: { anschrift: 'Ahornweg 7, 12345 Musterstadt', gueltigAb: '2027-01-15' },
            angaben: [
              { art: 'ANSCHRIFT', wert: 'Ahornweg 7, 12345 Musterstadt', eingetragen: false },
            ],
            empfaenger: [
              empfaenger,
              { ...empfaenger, schluessel: 'b', dokument: undefined },
              { ...empfaenger, schluessel: 'c', sicher: false },
              { ...empfaenger, schluessel: 'd', stand: 'VERSCHICKT', am: '2026-12-20' },
              { ...empfaenger, schluessel: 'e', stand: 'ERLEDIGT', am: '2026-12-20' },
              { ...empfaenger, schluessel: 'f', stand: 'NICHT_NOETIG', am: '2026-12-20' },
            ],
          },
        }),
      );
      await page.goto('/ueberblick/umzug');
      await expect(page.locator('app-empfaengerkarte')).toHaveCount(6);
      await page.locator('app-umzug button[aria-expanded]').click();
      await istBenutzbar(page, code, richtung);
      await page.locator('app-umzug section button').first().click();
      await expect(page.locator('app-umzugsangaben input')).toHaveCount(3);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();
      await page.goto('/ueberblick/vertraege/neu');
      await expect(page.locator('app-vertragsfelder select')).toHaveCount(3);
      await istBenutzbar(page, code, richtung);

      await page.goto('/dokumente?wer=alle&frage=Laubbläser');
      await page
        .locator('main li')
        .filter({ hasText: 'Laubbläser' })
        .locator('h2 a')
        .first()
        .click();
      await expect(page.locator('app-umzuege li').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/eingang?wer=alle');
      await page.locator('main li input').first().check();
      await page.locator('main li button').nth(1).click();
      await expect(page.locator('app-ordnerwahl select').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/dokumente/verlauf?wer=alle');
      await expect(page.locator('app-verlaufsliste li').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/dokumente/ordner');
      await page.locator('main li button').first().click();
      await page.locator('main li input[type=radio]').last().check();
      await expect(page.locator('main li .vorschau p').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      // Hier steht auch, was am Gerät einzustellen ist, denn der Bestand ist nur lesend eingehängt.
      await page.goto('/dokumente/umsortieren');
      await page.locator('main button').first().click();
      await expect(page.locator('main section h2').first()).toBeVisible();
      await expect(page.locator('main code').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/eingang/regeln');
      await page.locator('main li button').first().click();
      await expect(page.locator('main li select')).toBeVisible();
      await istBenutzbar(page, code, richtung);

      await page.goto('/eingang/verantwortliche');
      await expect(page.locator('main section select')).toHaveCount(2);
      await page.locator('main section select').first().selectOption({ index: 1 });
      await expect(page.locator('app-verantwortliche-formular input').first()).toBeVisible();
      await istBenutzbar(page, code, richtung);

      // Hier steht, was die Texterkennung an Nummern gefunden hat, erst noch ohne Person.
      await page.goto('/dokumente?wer=alle&frage=Einkommensteuer');
      await page
        .locator('main li')
        .filter({ hasText: 'steuerbescheid.png' })
        .locator('h2 a')
        .click();
      const fakt = page.locator('app-faktkarte').first();
      const knoepfe = fakt.locator('.knoepfe button');
      await knoepfe.nth(-2).click();
      await expect(fakt.locator('app-ausschnitt img')).toBeVisible();
      await knoepfe.last().click();
      await expect(fakt.locator('app-inhaberwahl input')).not.toHaveCount(0);
      await istBenutzbar(page, code, richtung);

      const anschrift = {
        id: 'f',
        dokument: 1,
        art: 'ANSCHRIFT',
        bezeichnung: 'Anschrift',
        wert: 'Musterstraße 5, 12345 Musterstadt',
        personen: ['Prüfung'],
        gemeinsam: false,
        fremd: false,
        zugeordnet: true,
        vomBild: true,
        pruefung: 'OFFEN',
        seite: 1,
        anfang: 0,
        ende: 5,
      };
      const feld = {
        art: 'TEXT',
        seite: 1,
        beschriftung: 'Anschrift der antragstellenden Person',
        geaendert: false,
        andere: [],
        optionen: [],
        mehrzeilig: false,
        lage: [1000, 1000, 5000, 1300],
      };
      const formular = {
        lage: 'BEREIT',
        llmFehlt: false,
        fuerMich: true,
        betroffene: ['Prüfung'],
        frist: '2027-02-15',
        unvollstaendig: true,
        stand: 'a',
        fassungen: [],
        unterschrift: 'BEREIT',
        originalVerlangt: true,
        felder: [
          {
            ...feld,
            nr: 1,
            wert: {
              wert: anschrift.wert,
              quelle: 'DOKUMENT',
              fakt: anschrift,
              hinweis: { schluessel: 'formular.pruefen', werte: {} },
              pruefen: true,
            },
          },
          {
            ...feld,
            nr: 2,
            geaendert: true,
            wert: { wert: 'Prüfung', quelle: 'SELBST', pruefen: false },
            vorschlag: { wert: 'Andere', quelle: 'KONTO', pruefen: false },
            andere: [{ wert: 'Musterstraße 5', quelle: 'ANGABE', seit: '2024-03-01' }],
          },
          { ...feld, nr: 5, art: 'ANKREUZEN', grund: 'ENTSCHEIDUNG' },
          { ...feld, nr: 6, art: 'AUSWAHL', grund: 'GELEERT', optionen: ['verheiratet'] },
          { ...feld, nr: 3, grund: 'FEHLT' },
          { ...feld, nr: 4, grund: 'NAME_UNKLAR' },
          { ...feld, nr: 7, art: 'UNTERSCHRIFT', grund: 'UNTERSCHRIFT' },
          {
            ...feld,
            nr: 1002,
            art: 'UNTERSCHRIFT',
            eigenes: true,
            beschriftung: '',
            wert: { wert: 'x', quelle: 'UNTERSCHRIFT', pruefen: false },
          },
        ],
      };
      const fassung = {
        id: 'g',
        name: 'Antrag ausgefüllt.pdf',
        groesse: 2048,
        am: '2026-12-26T10:00:00Z',
        person: 'Prüfung',
        loeschbar: true,
        unterschrieben: true,
      };
      const erledigt = { person: 'Prüfung', am: '2026-12-26' };
      const papier = {
        ...formular,
        ohneFelder: true,
        unsicher: false,
        felder: [
          { ...formular.felder[0], verschoben: true },
          { ...formular.felder[1], nr: 1001, beschriftung: '', eigenes: true },
          { ...formular.felder[1], nr: 3, lage: undefined },
        ],
      };
      const amDokument = new URL(page.url()).pathname;
      for (const json of [
        formular,
        papier,
        { ...papier, unsicher: true },
        { ...formular, fuerMich: false, felder: [] },
        { ...formular, erledigt, fassungen: [fassung] },
        { ...formular, email: 'k' },
      ]) {
        await page.route('**/api/dokumente/*/formular', (route) => route.fulfill({ json }));
        await page.goto(amDokument);
        await expect(page.locator('app-formular-abschnitt h2')).toBeVisible();
        await istBenutzbar(page, code, richtung);
        await page.goto(`${amDokument}/formular`);
        if (json === formular) {
          await page.locator('app-formular-feld').nth(1).locator('button').first().click();
          await expect(page.locator('app-formular-feld form')).toBeVisible();
        } else if (json === papier) {
          await page.locator('.ansicht > .gruppe button').first().click();
          await expect(page.locator('app-formular-schieber')).toBeVisible();
        } else {
          await expect(page.locator('.felder button').first()).toBeVisible();
        }
        await istBenutzbar(page, code, richtung);
        await page.unrouteAll();
      }
      const herkunft = [
        { schluessel: 'formular.empfaenger.formular', werte: { seite: 1 } },
        { schluessel: 'formular.empfaenger.dokument', werte: { titel: 'Bescheid' } },
      ];
      const adresse = 'antragsstelle@stadtverwaltung-musterhausen.example.com';
      for (const empfaenger of [
        [
          {
            adresse,
            herkunft,
            warnung: {
              schluessel: 'versand.warnung.fremd',
              werte: { adresse, absender: 'Stadt', quelle: 'Bescheid', bekannt: 'amt@example.com' },
            },
          },
        ],
        [],
      ]) {
        await page.route('**/api/dokumente/*/formular/versand', (route) =>
          route.fulfill({ json: { empfaenger, betreff: 'Antrag', text: 'Anbei' } }),
        );
        await page.goto(`/versand/formular?dokument=${amDokument.split('/').pop()}`);
        await expect(page.locator('main form')).toBeVisible();
        await istBenutzbar(page, code, richtung);
        await page.unrouteAll();
      }
      const text = (schluessel: string, werte: object = {}) => ({ schluessel, werte });
      const ausVertrag = {
        art: 'DOKUMENT',
        text: text('schreiben.herkunft.dokument', { titel: 'Mobilfunkvertrag', seite: 2 }),
        stelle: { dokument: 1, seite: 2, anfang: 0, ende: 5 },
      };
      const briefangabe = {
        feld: 'EMPFAENGER',
        form: 'ABSATZ',
        wert: 'Telekommunikationsgesellschaft Musterhausen\nMusterweg 7\n12345 Musterstadt',
        herkunft: ausVertrag,
        hinweis: text('schreiben.hinweis.nurName'),
        geaendert: false,
      };
      const schreiben = {
        art: 'KUENDIGUNG',
        dokument,
        worum: 'Mobilfunkvertrag',
        angaben: [
          briefangabe,
          { ...briefangabe, feld: 'TERMIN', form: 'TAG', wert: '31.12.2027' },
          {
            ...briefangabe,
            feld: 'BETREFF',
            form: 'ZEILE',
            geaendert: true,
            vorschlag: 'Kündigung',
            vorschlagsherkunft: ausVertrag,
          },
          { feld: 'NEUE_IBAN', form: 'IBAN', geaendert: false, vorschlag: buchung.iban },
          { feld: 'UNTERSCHRIFT', form: 'JA_ODER_NEIN', geaendert: false },
        ],
        fehlt: [],
        hinweise: [text('schreiben.hinweis.ankommen', { tag: '30.09.2027', tage: 12 })],
        form: {
          vorgabe: 'SCHRIFTFORM',
          satz: 'Die Kündigung bedarf der Schriftform.',
          titel: 'Mobilfunkvertrag',
          stelle: ausVertrag.stelle,
          text: text('schreiben.form.schriftform'),
        },
        unterschrift: 'BEREIT',
        unterschreiben: true,
        seiten: 2,
        stand: 'a',
        abgelegte: [{ ...fassung, schreiben: 'KUENDIGUNG' }],
      };
      await page.route('**/api/dokumente/*/schreiben', (route) =>
        route.fulfill({
          json: {
            moeglich: ['KUENDIGUNG', 'REKLAMATION', 'AENDERUNG'],
            vertrag: 1,
            abgelegte: schreiben.abgelegte,
          },
        }),
      );
      await page.goto(amDokument);
      await expect(page.locator('app-schreiben-abschnitt li')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      for (const json of [
        schreiben,
        { ...schreiben, fehlt: ['EMPFAENGER', 'NEUE_ANSCHRIFT'] },
        { ...schreiben, email: 'k' },
      ]) {
        await page.route('**/api/dokumente/*/schreiben/KUENDIGUNG', (route) =>
          route.fulfill({ json }),
        );
        await page.goto(`${amDokument}/schreiben/kuendigung`);
        await expect(page.locator('.felder button').first()).toBeVisible();
        if (json === schreiben) {
          await page.locator('app-brieffeld').first().locator('button').click();
          await expect(page.locator('app-brieffeld form')).toBeVisible();
        }
        await istBenutzbar(page, code, richtung);
      }
      await page.route('**/api/dokumente/*/schreiben/KUENDIGUNG/versand', (route) =>
        route.fulfill({ json: { empfaenger: [], betreff: 'Kündigung', text: 'Anbei' } }),
      );
      await page.goto(`/versand/schreiben?dokument=1&art=kuendigung`);
      await expect(page.locator('main form')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      await page.goto('/ueberblick/formulare');
      await istBenutzbar(page, code, richtung);

      await page.goto('/gibt-es-nicht');
      await istBenutzbar(page, code, richtung);
      await page.goto('/dokumente/einlesen');
      await page.locator('main li button').last().click();
      await expect(page.locator('main li form')).toBeVisible();
      await istBenutzbar(page, code, richtung);

      const angabe = {
        id: 'a',
        wert: 'Musterstraße 5, 12345 Musterstadt',
        gueltigAb: '2026-03-01',
        gueltigBis: '2026-04-01',
        herkunft: 'EINGABE',
        eingetragenAm: '2026-03-09',
      };
      const liste = { art: 'ANSCHRIFT', abgelaufen: true, kuenftige: [], fruehere: [] };
      await page.route('**/api/stammdaten', (route) =>
        route.fulfill({
          json: {
            angaben: [
              {
                ...liste,
                aktuell: angabe,
                kuenftige: [{ ...angabe, id: 'b' }],
                fruehere: [{ ...angabe, id: 'c', herkunft: 'DOKUMENT', dokument }],
              },
              { ...liste, art: 'KRANKENVERSICHERTENNUMMER', abgelaufen: false },
              { ...liste, art: 'AUSWEISNUMMER', abgelaufen: false },
            ],
            vorschlaege: [
              {
                art: 'ANSCHRIFT',
                wert: 'Musterweg 7, 12346 Musterstadt',
                bisher: angabe.wert,
                gueltigAb: '2026-05-01',
                ungeprueft: true,
                fakt: 'f',
                dokument,
                seite: 1,
                anfang: 0,
                ende: 5,
              },
            ],
          },
        }),
      );
      await page.goto('/einstellungen/angaben');
      await page.locator('main summary').click();
      await page.locator('[id="entfernen-a"]').click();
      await expect(page.locator('main .frage')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.locator('[id="aendern-AUSWEISNUMMER"]').click();
      await expect(page.locator('main form input')).toHaveCount(3);
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      const verwendung = {
        am: '2026-12-26T10:00:00Z',
        text: { schluessel: 'verlauf.unterschrift.gedruckt', werte: {} },
      };
      const seit = '2026-12-26T10:00:00Z';
      for (const lage of ['UNLESBAR', 'BEREIT']) {
        await page.route('**/api/unterschrift', (route) =>
          route.fulfill({
            json: {
              stand: { lage, seit },
              verwendungen: [{ ...verwendung, nummer: 1, titel: 'Antrag' }, verwendung],
            },
          }),
        );
        await page.goto('/einstellungen/unterschrift');
        await page.locator('#unterschrift-loeschen').click();
        await expect(page.locator('main .frage')).toBeVisible();
        await istBenutzbar(page, code, richtung);
        await page.unrouteAll();
      }

      const aufgabe = {
        bezeichnung: { schluessel: 'auftrag.art.hochladungenAufraeumen', werte: {} },
        ursache: { schluessel: 'auftrag.ursache.keinRecht', werte: {} },
        fehlerklassen: 'UncheckedIOException, AccessDeniedException',
        seit,
        versuche: 5,
      };
      await page.route('**/api/auftraege/gescheitert?*', (route) =>
        route.fulfill({
          json: {
            gesamt: 60,
            arten: [{ art: 'x', bezeichnung: aufgabe.bezeichnung, anzahl: 1200 }],
            eintraege: [
              { ...aufgabe, id: '01a2b636-1615-70b6-a4a5-99e571d25630', lage: 'GESCHEITERT' },
              { ...aufgabe, id: '01a2b636-1615-70b6-a4a5-99e571d25631', lage: 'GESCHEITERT' },
              {
                ...aufgabe,
                id: '01a2b636-1615-70b6-a4a5-99e571d25632',
                lage: 'PAUSE',
                naechster: '2026-12-26T10:16:00Z',
              },
              ...['WARTET', 'WARTET_AUF_LLM', 'LAEUFT'].map((lage) => ({
                ...aufgabe,
                id: lage,
                lage,
              })),
            ],
          },
        }),
      );
      await page.goto('/einstellungen/aufgaben');
      await page.locator('main summary').first().click();
      await page.locator('main li .knoepfe button').nth(1).click();
      await expect(page.locator('main .frage')).toBeVisible();
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      await page.route('**/api/llm/wecken', (route) =>
        route.fulfill({
          json: {
            moeglich: true,
            weckerDa: false,
            angaben: {
              mac: '3c:7c:3f:12:a4:9e',
              hoechstensMinuten: 3,
              abDokumenten: 10,
              taeglichUm: '18:00',
              ruheVon: '22:00',
              ruheBis: '07:00',
              nachlaufMinuten: 15,
            },
            programm: { zuletzt: '2026-12-27T10:03:00Z' },
            letzter: {
              anlass: 'AUFGABEN',
              ergebnis: 'OHNE_LLM',
              beginn: '2026-12-27T10:00:00Z',
              bis: '2026-12-27T10:03:00Z',
              schonWach: false,
              wachAm: '2026-12-27T10:00:41Z',
              endeAm: '2026-12-27T10:03:00Z',
            },
          },
        }),
      );
      await page.goto('/einstellungen');
      await expect(page.locator('app-sprachwahl app-ki-hinweis')).toHaveText(await hinweis(code));
      await istBenutzbar(page, code, richtung);
      // Jedes Formular einmal aufklappen.
      for (const teil of [
        'app-mein-konto',
        'app-personen',
        'app-gruppen',
        'app-sprachmodell',
        'app-llm-pc',
        'app-websuche',
      ]) {
        // Ist etwas eingestellt, steht hinter „Ändern“ noch „Entfernen“.
        const knopf =
          teil === 'app-sprachmodell' || teil === 'app-llm-pc'
            ? page.locator(`${teil} button[aria-expanded]`).first()
            : page.locator(`${teil} button:not([type=submit])`).last();
        await knopf.click();
        await expect(page.locator(`${teil} form`)).toBeVisible();
      }
      await page.locator('app-llm-pc summary').click();
      await istBenutzbar(page, code, richtung);
      await page.unrouteAll();

      await page.locator('app-offene-punkte button').click();
      const schritte = page.locator('app-einrichtung nav button');
      await expect(schritte.first()).toBeVisible();
      for (let i = 0; i < (await schritte.count()); i++) {
        await schritte.nth(i).click();
        await expect(schritte.nth(i)).toHaveAttribute('aria-current', 'step');
        for (const klappe of await page.locator('app-einrichtung summary').all()) {
          await klappe.click();
        }
        await istBenutzbar(page, code, richtung);
      }
    });
  });
}

test('auf Deutsch steht kein Hinweis auf eine Übersetzung', async ({ page }) => {
  await page.goto('/einstellungen');
  await expect(page.locator('html')).toHaveAttribute('lang', 'de');
  await meldeAn(page, 'pruefung');
  await expect(page.getByRole('heading', { name: 'Einstellungen', level: 1 })).toBeVisible();
  await expect(page.getByText(/mit KI erzeugt/)).toHaveCount(0);
});

test('zwei Personen nutzen die App gleichzeitig in verschiedenen Sprachen', async ({
  page,
  browser,
}, { project }) => {
  await page.goto('/einstellungen');
  await meldeAn(page, 'pruefung');
  const person = `sprache-${project.name.toLowerCase()}-${Date.now()}`;
  const personen = page.locator('app-personen');
  await personen.getByRole('button', { name: 'Person anlegen' }).click();
  await personen.getByLabel('Name', { exact: true }).fill(person);
  await personen.getByLabel('Anmeldename').fill(person);
  await personen.locator('input[name=passwort]').fill('vorlaeufig-fuer-die-pruefung');
  await personen.getByRole('button', { name: 'Konto anlegen' }).click();
  await expect(personen.getByText(`${person} kann sich jetzt anmelden`)).toBeVisible();

  const andere = await seiteFuer(browser, 'en-XA', page);
  await andere.goto('/einstellungen');
  await andere.locator('#sprachwahl').selectOption('ar-XB');
  await expect(andere.locator('html')).toHaveAttribute('dir', 'rtl');
  await meldeAn(andere, person, 'vorlaeufig-fuer-die-pruefung');
  await andere.locator('input[name=bisher]').fill('vorlaeufig-fuer-die-pruefung');
  await andere.locator('input[name=neu]').fill(PASSWORT);
  await istBenutzbar(andere, 'ar-XB', 'rtl');
  await andere.locator('button[type=submit]').first().click();
  await expect(andere.locator('app-mein-konto')).toBeVisible();

  // Die Wahl gehört zum Konto, nicht zum Browser, und bleibt nach dem Neuladen.
  await Promise.all([page.reload(), andere.reload()]);
  await expect(andere.locator('html')).toHaveAttribute('lang', 'ar-XB');
  await expect(page.locator('html')).toHaveAttribute('lang', 'de');
  await expect(page.getByRole('heading', { name: 'Einstellungen', level: 1 })).toBeVisible();
  await andere.locator('#sprachwahl').selectOption('de');
  await expect(andere.getByRole('heading', { name: 'Einstellungen', level: 1 })).toBeVisible();
  await expect(andere.locator('html')).toHaveAttribute('dir', 'ltr');
  await andere.context().close();
});
