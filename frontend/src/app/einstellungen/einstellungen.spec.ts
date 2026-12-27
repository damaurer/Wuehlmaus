import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Einstellungen } from './einstellungen';
import { wortlaut } from '../sprache/wortlaut.testhilfe';

describe('Einstellungen', () => {
  function starte() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const ansicht = TestBed.createComponent(Einstellungen);
    const seite = ansicht.nativeElement as HTMLElement;
    ansicht.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/bundesland').flush({});
    return {
      ansicht,
      seite,
      http,
      meldung: () => seite.querySelector('app-seite section [role=status]')?.textContent,
    };
  }

  it('zeigt, dass das Backend bereit ist', async () => {
    const { ansicht, http, meldung } = starte();
    expect(meldung()).toBe('Das Backend wird geprüft …');

    http.expectOne('/api/zustand').flush({ bereit: true, hinweise: [] });
    await ansicht.whenStable();

    expect(meldung()).toBe('Das Backend ist bereit.');
  });

  it('zeigt, dass dem Backend etwas fehlt', async () => {
    const { ansicht, http, meldung } = starte();
    http.expectOne('/api/zustand').flush({ bereit: false, hinweise: [] });
    await ansicht.whenStable();

    expect(meldung()).toBe('Das Backend ist nicht bereit.');
  });

  it('zeigt Hinweise des Backends', async () => {
    const { ansicht, seite, http, meldung } = starte();
    http
      .expectOne('/api/zustand')
      .flush({ bereit: true, hinweise: [wortlaut('Der Hauptschlüssel fehlt.')] });
    await ansicht.whenStable();

    expect(meldung()).toBe('Das Backend ist bereit.');
    expect(seite.querySelector('section .hinweis')?.textContent).toBe('Der Hauptschlüssel fehlt.');
  });

  it('führt nur den Verwalter zu den gescheiterten Aufgaben', async () => {
    const { ansicht, seite, http } = starte();
    const hinweis = { schluessel: 'zustand.auftraegeGescheitert', werte: { anzahl: 2 } };
    http.expectOne('/api/zustand').flush({ bereit: true, hinweise: [hinweis] });
    await ansicht.whenStable();

    expect(seite.querySelector('section .hinweis')?.textContent).toContain('gescheitert sind: 2.');
    expect(seite.querySelector('a[href="/einstellungen/aufgaben"]')).toBeNull();
  });

  it('zeigt einen Ausfall und prüft auf Wunsch erneut', async () => {
    const { ansicht, seite, http, meldung } = starte();
    http.expectOne('/api/zustand').flush('', { status: 502, statusText: 'Bad Gateway' });
    await ansicht.whenStable();
    expect(meldung()).toBe('Das Backend ist nicht bereit.');

    [...seite.querySelectorAll('button')].at(-1)?.click();
    ansicht.detectChanges();
    http.expectOne('/api/zustand').flush({ bereit: true, hinweise: [] });
    await ansicht.whenStable();

    expect(meldung()).toBe('Das Backend ist bereit.');
  });
});
