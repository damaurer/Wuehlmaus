import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Anmeldung } from '../anmeldung/anmeldung';
import { wortlaut } from '../sprache/wortlaut.testhilfe';
import { Einrichtung } from './einrichtung';

describe('Einrichtung', () => {
  const erika = {
    id: 'e',
    name: 'Erika',
    anmeldename: 'erika',
    rolle: 'VERWALTER',
    passwortVorlaeufig: false,
  };
  const schritt = (art: string, erledigt = false, bearbeitet = false) => ({
    art,
    erledigt,
    bearbeitet,
  });

  async function starte(laeuft: boolean, ...schritte: object[]) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const anmeldung = TestBed.inject(Anmeldung);
    const geladen = anmeldung.lade();
    http
      .expectOne('/api/anmeldung')
      .flush({ eingerichtet: true, einrichtungLaeuft: laeuft, person: erika });
    await geladen;
    const ansicht = TestBed.createComponent(Einrichtung);
    const seite = ansicht.nativeElement as HTMLElement;
    ansicht.detectChanges();
    http.expectOne('/api/einrichtung').flush({ laeuft, schritte });
    const titel = async (erwartet: string) => {
      await vi.waitFor(() => {
        ansicht.detectChanges();
        expect(seite.querySelector('h1')?.textContent?.trim()).toBe(erwartet);
      });
    };
    const knopf = (name: string) =>
      [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === name);
    return { ansicht, anmeldung, http, seite, titel, knopf };
  }

  it('beginnt beim ersten Schritt, zu dem es noch keine Antwort gibt', async () => {
    const { http, titel, knopf } = await starte(
      true,
      schritt('GERAET', false, true),
      schritt('LLM', true, false),
      schritt('PERSONEN'),
    );
    // Schon erledigt, aber noch nicht gesehen
    await titel('Einrichtung: Schritt 3 von 4');
    expect(knopf('Überspringen')).toBeUndefined();

    knopf('Weiter')!.click();
    http.expectOne({ method: 'POST', url: '/api/einrichtung/LLM/bestaetigung' }).flush(null);
    await titel('Einrichtung: Schritt 4 von 4');
    knopf('Überspringen')!.click();
    http.expectOne({ method: 'POST', url: '/api/einrichtung/PERSONEN/ueberspringen' }).flush(null);
    await titel('Einrichtung: Abschluss');
  });

  it('bleibt beim Schritt, wenn das Backend ablehnt', async () => {
    const { ansicht, http, seite, titel, knopf } = await starte(
      true,
      schritt('GERAET', true),
      schritt('LLM'),
      schritt('PERSONEN'),
    );
    await titel('Einrichtung: Schritt 2 von 4');
    knopf('Weiter')!.click();
    http
      .expectOne({ method: 'POST', url: '/api/einrichtung/GERAET/bestaetigung' })
      .flush({ text: wortlaut('Hier fehlt noch etwas.') }, { status: 409, statusText: 'Conflict' });
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=alert]')?.textContent).toContain('Hier fehlt noch etwas.');
    });
    await titel('Einrichtung: Schritt 2 von 4');
  });

  it('beginnt aus den Einstellungen beim ersten offenen Punkt und schließt nichts ab', async () => {
    const { anmeldung, http, titel, knopf } = await starte(
      false,
      schritt('GERAET', true),
      schritt('LLM', false, true),
      schritt('PERSONEN', true, true),
    );
    anmeldung.oeffneEinrichtung();
    await titel('Einrichtung: Schritt 3 von 4');
    expect(anmeldung.schritt()).toBe('einrichtung');
    knopf('Einrichtung schließen')!.click();
    expect(anmeldung.schritt()).toBe('fertig');
    http.expectNone({ method: 'POST', url: '/api/einrichtung/abschluss' });
  });

  it('zeigt am Ende, was offen ist, und meldet den Abschluss', async () => {
    const { anmeldung, http, seite, titel, knopf } = await starte(
      true,
      schritt('GERAET', false, true),
      schritt('LLM', false, true),
      schritt('PERSONEN', true, true),
    );
    await titel('Einrichtung: Abschluss');
    expect(seite.textContent).toContain('2 Schritte sind noch offen.');
    knopf('Wühlmaus benutzen')!.click();
    http.expectOne({ method: 'POST', url: '/api/einrichtung/abschluss' }).flush(null);
    await vi.waitFor(() => expect(anmeldung.schritt()).toBe('fertig'));
  });
});
