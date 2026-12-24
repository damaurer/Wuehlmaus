import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

const umbenannt = {
  id: 'v2',
  am: '2026-01-03T10:00:00Z',
  art: 'dokument_umbenannt',
  nummer: 7,
  titel: 'Mietvertrag',
  person: 'Erika',
  text: { schluessel: 'verlauf.umbenannt', werte: { alt: 'Scan', neu: 'Mietvertrag' } },
  ruecknahme: 'MOEGLICH',
};
const eingeordnet = {
  ...umbenannt,
  id: 'v1',
  am: '2026-01-02T10:00:00Z',
  art: 'dokument_eingeordnet',
  person: undefined,
  text: { schluessel: 'verlauf.eingeordnet', werte: { ordner: 'Erika / Wohnen / 2024' } },
  ruecknahme: 'NIE',
};
const RUECKNAHME = '/api/dokumente/7/verlauf/v2/ruecknahme';
const KNOPF = 'Rückgängig machen: Umbenannt von „Scan“ in „Mietvertrag“';

describe('Verlauf', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const eintraege = () =>
    [...seite().querySelectorAll('li')].map((e) =>
      [...e.querySelectorAll('p')].map((teil) => teil.textContent?.trim()).join(' '),
    );
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    );

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function beantworte(adresse: string, antwort: object | null, status = 200) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage.request;
  }

  async function oeffne(adresse: string) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
    await TestBed.inject(Router).navigateByUrl(adresse);
  }

  const liste = (...gezeigt: object[]) => ({ eintraege: gezeigt, weitere: false, letzter: 'v1' });

  it('zeigt, was geschah, und macht nur rückgängig, was geht', async () => {
    await oeffne('/dokumente/verlauf');
    const alt = {
      ...umbenannt,
      id: 'v0',
      ruecknahme: 'GEHT_NICHT',
      grund: { schluessel: 'verlauf.grund.neuere' },
    };
    await beantworte('/api/verlauf', liste(umbenannt, eingeordnet, alt));
    expect(eintraege()[0]).toMatch(/^Mietvertrag Umbenannt von „Scan“ in „Mietvertrag“ .*, Erika/);
    expect(eintraege()[1]).toMatch(/Eingeordnet in Erika \/ Wohnen \/ 2024 .*, von selbst$/);
    expect(eintraege()[2]).toContain('Mach zuerst diese rückgängig.');
    expect(seite().querySelectorAll('li button')).toHaveLength(1);

    knopf(KNOPF)!.click();
    const anfrage = await beantworte(RUECKNAHME, null, 204);
    expect(anfrage.body).toEqual({ sichtBestaetigt: false });
    await beantworte('/api/verlauf', liste({ ...umbenannt, ruecknahme: 'ERLEDIGT' }));
    expect(eintraege()[0]).toContain('Inzwischen rückgängig gemacht');
    expect(seite().querySelector('.meldung')?.textContent?.trim()).toBe('Rückgängig gemacht.');
    expect(document.activeElement).toBe(seite().querySelector('.meldung'));
  });

  it('fragt nach, wenn danach andere das Dokument sehen', async () => {
    await oeffne('/dokumente/verlauf');
    await beantworte('/api/verlauf', liste(umbenannt));
    const text = { schluessel: 'vorschlag.ichNichtMehr', werte: { dokumente: 1 } };
    knopf(KNOPF)!.click();
    await beantworte(RUECKNAHME, { text }, 409);
    expect(eintraege()[0]).toContain('Du selbst siehst danach ein Dokument nicht mehr.');
    knopf('Abbrechen')!.click();
    await zeichne();
    expect(knopf('Trotzdem rückgängig machen')).toBeUndefined();

    knopf(KNOPF)!.click();
    await beantworte(RUECKNAHME, { text }, 409);
    knopf('Trotzdem rückgängig machen')!.click();
    const anfrage = await beantworte(RUECKNAHME, null, 204);
    expect(anfrage.body).toEqual({ sichtBestaetigt: true });
  });

  it('sagt, warum es nicht mehr geht, und lädt neu', async () => {
    await oeffne('/dokumente/verlauf');
    await beantworte('/api/verlauf', liste(umbenannt));
    knopf(KNOPF)!.click();
    await beantworte(RUECKNAHME, { text: { schluessel: 'verlauf.grund.anders' } }, 412);
    expect(seite().querySelector('[role=alert]')?.textContent?.trim()).toBe(
      'Inzwischen hat sich daran etwas geändert.',
    );
    await beantworte('/api/verlauf', liste(eingeordnet));
    expect(eintraege()).toHaveLength(1);
  });

  it('merkt sich Filter und Stelle in der Adresse', async () => {
    await oeffne('/dokumente/verlauf?vor=v9');
    await beantworte('/api/verlauf?vor=v9', { ...liste(umbenannt), weitere: true });
    const aeltere = [...seite().querySelectorAll('nav a')].map((a) => a.getAttribute('href'));
    expect(aeltere).toEqual(['/dokumente/verlauf', '/dokumente/verlauf?vor=v1']);

    knopf('Alle')!.click();
    await beantworte('/api/verlauf?alle=true', liste());
    expect(seite().textContent).toContain('Hier ist noch nichts geschehen.');
    seite().querySelector('input')!.click();
    await beantworte('/api/verlauf?alle=true&nurPersonen=true', liste());
    expect(TestBed.inject(Router).url).toBe('/dokumente/verlauf?wer=alle&nurPersonen=true');
  });
});
