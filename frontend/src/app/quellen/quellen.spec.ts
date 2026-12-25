import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Quellen } from './quellen';

describe('Quellen', () => {
  const erika = { id: 'e', name: 'Erika' };
  const grund = { besitz: 'INHALT', aktiv: true, dokumente: 0, neu: 0, gescheitert: 0 };
  const eingang = { ...grund, id: 'q1', art: 'EINGANG', name: 'Eingang' };
  const scanner = {
    ...grund,
    id: 'q2',
    art: 'EINGANGSORDNER',
    name: 'Scanner von Erika',
    pfad: 'Eingang/Scanner von Erika',
    besitz: 'PERSON',
    person: erika,
    nachgesehenAm: '2026-01-02T10:00:00Z',
    dokumente: 12,
    neu: 3,
    gescheitert: 2,
  };
  const downloads = {
    ...grund,
    id: 'q3',
    art: 'ORDNER',
    name: 'Downloads',
    pfad: 'pc/downloads',
    problem: { schluessel: 'quellen.problem.nichtLesbar', werte: {} },
  };

  async function starte(rolle = 'VERWALTER', ich = 'e') {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: Anmeldung, useValue: { person: signal({ ...erika, id: ich, rolle }) } },
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Quellen);
    ansicht.detectChanges();
    http.expectOne('/api/quellen').flush([eingang, scanner, downloads]);
    http.expectOne('/api/personen/namen').flush([erika]);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name)!
        .click();
      ansicht.detectChanges();
      await Promise.resolve();
    };
    const zeilen = () =>
      [...seite.querySelectorAll('li')].map((z) => z.textContent!.replace(/\s+/g, ' ').trim());
    const feld = (name: string) =>
      seite.querySelector<HTMLInputElement | HTMLSelectElement>(`[name=${name}]`)!;
    return { ansicht, seite, http, klicke, zeilen, feld };
  }

  it('zeigen je Quelle, was ankam und was fehlt', async () => {
    const { seite, zeilen } = await starte();
    const [erste, zweite, dritte] = zeilen();
    expect(erste).toContain('Noch kein Dokument');
    expect(erste).toContain('Noch nicht nachgesehen');
    expect(zweite).toContain('Ordner in der Ablage: Eingang/Scanner von Erika');
    expect(zweite).toContain('Alles gehört Erika.');
    expect(zweite).toContain('12 Dokumente, neu in 30 Tagen: 3');
    expect(zweite).toContain('Zuletzt nachgesehen: 2. Januar 2026');
    expect(zweite).not.toContain('Gezählt sind nur');
    expect(seite.querySelector('li a')?.getAttribute('href')).toBe('/dokumente/einlesen');
    expect(dritte).toContain('Gestört');
    expect(dritte).toContain('Dieser Ordner fehlt oder lässt sich nicht lesen.');
  });

  it('lassen nur den Verwalter etwas ändern', async () => {
    const { seite } = await starte('MITGLIED');
    expect(seite.querySelectorAll('input, button')).toHaveLength(0);
    expect(seite.textContent).toContain('nur der Verwalter');
  });

  it('sagen dem Verwalter, dass er bei der Quelle einer anderen Person nicht alles sieht', async () => {
    const { zeilen } = await starte('VERWALTER', 'v');
    expect(zeilen()[1]).toContain('sieht bis zum Einordnen nur Erika.');
  });

  it('legen einen Ordner für den Scanner einer Person an', async () => {
    const { http, klicke, feld } = await starte();
    await klicke('Quelle hinzufügen');
    feld('name').value = 'Fax';
    feld('besitz').value = 'e';
    await klicke('Quelle speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/quellen' }).request.body).toEqual({
      art: 'EINGANGSORDNER',
      name: 'Fax',
      besitz: 'PERSON',
      person: 'e',
    });
  });

  it('nehmen einen vorhandenen Ordner, den man Ebene für Ebene aussucht', async () => {
    const { ansicht, seite, http, klicke, feld } = await starte();
    await klicke('Quelle hinzufügen');
    seite.querySelectorAll<HTMLInputElement>('input[type=radio]')[1].click();
    const beantworte = async (pfad: string, unterordner: object[]) => {
      ansicht.detectChanges();
      http
        .expectOne((a) => a.url === '/api/quellen/ordner' && a.params.get('pfad') === pfad)
        .flush({ eingestellt: true, unterordner });
      await ansicht.whenStable();
    };
    await beantworte('', [{ name: 'pc', pfad: 'pc' }]);
    await klicke('pc');
    await beantworte('pc', [{ name: 'scans', pfad: 'pc/scans' }]);
    await klicke('scans');
    await beantworte('pc/scans', []);
    expect(seite.textContent).toContain('Ausgewählt: pc/scans');
    await klicke('Eine Ebene höher');
    await beantworte('pc', [{ name: 'scans', pfad: 'pc/scans' }]);
    feld('name').value = 'PC';
    await klicke('Quelle speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/quellen' }).request.body).toEqual({
      art: 'ORDNER',
      name: 'PC',
      pfad: 'pc',
      besitz: 'INHALT',
    });
  });

  it('stellen den Schalter zurück, wenn das Abschalten scheitert', async () => {
    const { ansicht, seite, http } = await starte();
    const schalter = seite.querySelectorAll<HTMLInputElement>('[role=switch]')[1];
    schalter.click();
    const aufruf = http.expectOne({ method: 'PUT', url: '/api/quellen/q2/aktiv' });
    expect(aufruf.request.body).toEqual({ aktiv: false });
    aufruf.flush(null, { status: 500, statusText: 'Fehler' });
    await vi.waitFor(() => expect(schalter.checked).toBe(true));
    ansicht.detectChanges();
    expect(seite.querySelector('[role=status]')?.textContent).not.toBe('');
  });

  it('ändern Name und Besitzer, beim Eingang geht das nicht', async () => {
    const { seite, http, klicke, feld } = await starte();
    expect(seite.querySelectorAll('li')[0].querySelector('button')).toBeNull();
    await klicke('Quelle Scanner von Erika ändern');
    expect([feld('name').value, feld('besitz').value]).toEqual(['Scanner von Erika', 'e']);
    feld('besitz').value = 'GEMEINSAM';
    await klicke('Quelle speichern');
    expect(http.expectOne({ method: 'PUT', url: '/api/quellen/q2' }).request.body).toEqual({
      name: 'Scanner von Erika',
      besitz: 'GEMEINSAM',
    });
  });
});
