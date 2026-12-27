import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { angabe } from '../sprache/texte';
import { wortlaut } from '../sprache/wortlaut.testhilfe';
import { Websuchkarte } from './websuchkarte';

describe('Websuchkarte', () => {
  const name = { anfang: 0, ende: 4, was: angabe('websuche.fund.name') };
  const PRUEFUNG = '/api/websuche/pruefung';
  const SUCHE = '/api/websuche/karten/w1/suche';

  function starte(suchtext: string, persoenliches: object[] = []) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const ansicht = TestBed.createComponent(Websuchkarte);
    ansicht.componentRef.setInput('karte', { id: 'w1', suchtext, persoenliches });
    ansicht.detectChanges();
    const seite = ansicht.nativeElement as HTMLElement;
    const http = TestBed.inject(HttpTestingController);
    return {
      ansicht,
      seite,
      http,
      knopf: () => seite.querySelector<HTMLButtonElement>('button[type=submit]')!,
      tippe: (text: string) => {
        const feld = seite.querySelector('textarea')!;
        feld.value = text;
        feld.dispatchEvent(new Event('input'));
        ansicht.detectChanges();
      },
      /** Wartet, bis die Anfrage gestellt ist. */
      beantworte: async (url: string, antwort: object, status = 200) => {
        const anfrage = await vi.waitFor(() => {
          ansicht.detectChanges();
          return http.expectOne(url);
        });
        anfrage.flush(antwort, { status, statusText: String(status) });
        await new Promise((weiter) => setTimeout(weiter));
        ansicht.detectChanges();
        return anfrage.request.body;
      },
    };
  }

  it('schickt erst beim Antippen etwas und zeigt die Treffer mit ihrer Herkunft', async () => {
    const { seite, http, knopf, beantworte } = starte('Elterngeld 2026');
    http.expectNone(() => true);

    knopf().click();
    const inhalt = await beantworte(SUCHE, [
      { titel: 'Elterngeld', adresse: 'https://amt.example/a', auszug: 'So viel gibt es' },
    ]);

    expect(inhalt).toEqual({ text: 'Elterngeld 2026', zugelassen: [] });
    expect(seite.querySelector('h4')?.textContent).toContain('Aus dem Web');
    const link = seite.querySelector('li a')!;
    expect(link.getAttribute('href')).toBe('https://amt.example/a');
    expect(link.getAttribute('rel')).toBe('noopener noreferrer');
    expect(seite.querySelector('li')?.textContent).toContain('amt.example');
  });

  it('sucht mit einem Namen nur, wenn die Person ihn eigens erlaubt', async () => {
    const { ansicht, seite, http, knopf, beantworte } = starte('Mira Schule', [name]);
    expect(seite.querySelector('mark')?.textContent).toBe('Mira');
    expect(knopf().disabled).toBe(true);
    seite.querySelector('form')!.dispatchEvent(new Event('submit'));
    http.expectNone(() => true);

    seite.querySelector<HTMLInputElement>('input[type=checkbox]')!.click();
    ansicht.detectChanges();
    knopf().click();

    expect(await beantworte(SUCHE, [])).toEqual({ text: 'Mira Schule', zugelassen: ['Mira'] });
    expect(seite.textContent).toContain('Dazu findet die Suche nichts');
  });

  it('prüft einen geänderten Text, bevor er hinausdarf', async () => {
    const { seite, knopf, tippe, beantworte } = starte('Schule');
    tippe('Mira \n Schule ');
    expect(knopf().disabled).toBe(true);

    expect(await beantworte(PRUEFUNG, [name])).toEqual({ text: 'Mira Schule' });
    expect(knopf().disabled).toBe(true);
    expect(seite.querySelector('mark')?.textContent).toBe('Mira');

    tippe('Schule');
    await beantworte(PRUEFUNG, []);
    expect(knopf().disabled).toBe(false);
  });

  it('lässt nichts hinaus, solange die Prüfung nicht geht', async () => {
    const { seite, tippe, beantworte } = starte('Schule');
    tippe('Schule Ferien');
    await beantworte(PRUEFUNG, {}, 500);

    expect(seite.querySelector('button[type=submit]')).toBeNull();
    expect(seite.textContent).toContain('Solange geht nichts hinaus');
  });

  it('nennt den Grund, wenn die Suche scheitert', async () => {
    const { seite, knopf, beantworte } = starte('Schule');
    knopf().click();
    await beantworte(SUCHE, { text: wortlaut('Der Suchdienst ist nicht erreichbar.') }, 503);

    expect(seite.querySelector('[role=alert]')?.textContent).toContain('nicht erreichbar');
  });
});
