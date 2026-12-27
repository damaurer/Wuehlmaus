import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Aufgaben } from './aufgaben';

const ADRESSE = '/api/auftraege/gescheitert';
const text = (schluessel: string) => ({ schluessel, werte: {} });
const eintrag = {
  id: 'a',
  bezeichnung: text('auftrag.art.sicherungErstellen'),
  lage: 'GESCHEITERT',
  seit: '2026-12-27T10:00:00Z',
  versuche: 5,
  ursache: text('auftrag.ursache.keinPlatz'),
};

describe('Aufgaben', () => {
  async function starte(liste: object) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const ansicht = TestBed.createComponent(Aufgaben);
    const seite = ansicht.nativeElement as HTMLElement;
    const http = TestBed.inject(HttpTestingController);
    const antworte = async (inhalt: object) => {
      ansicht.detectChanges();
      http.expectOne(`${ADRESSE}?seite=0`).flush(inhalt);
      await ansicht.whenStable();
      ansicht.detectChanges();
    };
    await antworte(liste);
    const knopf = (name: string) =>
      [...seite.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
    return { ansicht, seite, http, antworte, knopf };
  }

  it('wiederholt auch bei doppeltem Tippen nur einmal und zeigt, dass es läuft', async () => {
    const { ansicht, seite, http, antworte, knopf } = await starte({
      gesamt: 1,
      arten: [],
      eintraege: [eintrag],
    });
    expect(seite.textContent).toContain('Es war kein Speicherplatz mehr frei.');
    expect(seite.textContent).toContain('nach 5 Versuchen');

    const wiederholen = knopf('Wiederholen');
    wiederholen?.click();
    wiederholen?.click();
    http.expectOne({ method: 'POST', url: `${ADRESSE}/a/versuch` }).flush(null);
    await new Promise((weiter) => setTimeout(weiter));
    await antworte({ gesamt: 1, arten: [], eintraege: [{ ...eintrag, lage: 'LAEUFT' }] });

    expect(seite.textContent).toContain('Läuft gerade.');
    expect(knopf('Wiederholen')).toBeUndefined();
    ansicht.destroy();
  });

  it('verwirft erst nach einer Rückfrage', async () => {
    const { ansicht, seite, http, antworte, knopf } = await starte({
      gesamt: 1,
      arten: [],
      eintraege: [eintrag],
    });
    knopf('Verwerfen')?.click();
    ansicht.detectChanges();
    http.expectNone(`${ADRESSE}/a`);
    expect(seite.textContent).toContain('Diese Aufgabe verwerfen?');

    knopf('Verwerfen')?.click();
    http.expectOne({ method: 'DELETE', url: `${ADRESSE}/a` }).flush(null);
    await new Promise((weiter) => setTimeout(weiter));
    await antworte({ gesamt: 0, arten: [], eintraege: [] });

    expect(seite.textContent).toContain('Verworfen: Tägliche Sicherung.');
    expect(seite.textContent).toContain('Es ist nichts gescheitert.');
  });

  it('bietet an, alle einer Art zu wiederholen, wenn es mehrere sind', async () => {
    const art = 'datei_aufnehmen';
    const { seite, http, knopf } = await starte({
      gesamt: 13,
      arten: [
        { art, bezeichnung: text('auftrag.art.dateiAufnehmen'), anzahl: 12 },
        { art: 'sicherung_erstellen', bezeichnung: eintrag.bezeichnung, anzahl: 1 },
      ],
      eintraege: [eintrag],
    });
    expect(seite.querySelectorAll('.arten li')).toHaveLength(1);

    knopf('Alle 12 wiederholen')?.click();
    http.expectOne({ method: 'POST', url: `${ADRESSE}/versuch?art=${art}` }).flush({ anzahl: 12 });
  });
});
