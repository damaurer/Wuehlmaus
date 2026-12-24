import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding, outputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { umgebung } from './ausschnitt';
import { type Fakt, Faktkarte } from './faktkarte';

const fakt: Fakt = {
  id: 'k1',
  dokument: 7,
  art: 'STEUERNUMMER',
  wert: '198/215/08154',
  pruefung: 'OFFEN',
  vomBild: true,
  fremd: false,
  personen: ['Erika Muster'],
  gemeinsam: false,
  zugeordnet: false,
  giltAb: '2025-05-06',
  seite: 2,
  anfang: 14,
  ende: 27,
};
const seite = {
  text: 'Steuernummer: 198/215/08154',
  woerter: [
    [0, 13, 1000, 2000, 2500, 2200],
    [14, 27, 2600, 2000, 4000, 2200],
  ],
  wartet: false,
  unsicher: false,
};

describe('Faktkarte', () => {
  const veraltet = vi.fn();
  const gezeigt = signal(fakt);
  let http: HttpTestingController;

  async function zeige(neu: Partial<Fakt>, gross = true) {
    veraltet.mockClear();
    gezeigt.set({ ...fakt, ...neu });
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    const karte = TestBed.createComponent(Faktkarte, {
      bindings: [
        inputBinding('fakt', gezeigt),
        inputBinding('gross', () => gross),
        outputBinding('veraltet', veraltet),
      ],
    });
    karte.detectChanges();
    const element = karte.nativeElement as HTMLElement;
    return {
      element,
      zeichne: async () => {
        await new Promise((weiter) => setTimeout(weiter));
        karte.detectChanges();
      },
      knoepfe: () => [...element.querySelectorAll('button')].map((k) => k.textContent?.trim()),
      druecke: (name: string) =>
        [...element.querySelectorAll('button')]
          .find((k) => k.textContent?.trim() === name)!
          .click(),
    };
  }

  it('zeigt den ungeprüften Wert mit dem Ausschnitt und führt zur Stelle', async () => {
    const karte = await zeige({});
    http.expectOne('/api/dokumente/7/seiten/2').flush(seite);
    await karte.zeichne();
    expect(karte.element.querySelector('.wert')?.textContent?.trim()).toBe('198/215/08154');
    expect(karte.element.textContent).toContain('Ungeprüft');
    expect(karte.element.textContent).toContain('Stand 6. Mai 2025');
    const bild = karte.element.querySelector('img')!;
    expect(bild.getAttribute('src')).toBe('/api/dokumente/7/seiten/2/bild?ngsw-bypass');
    expect(bild.alt).toContain('198/215/08154');
    expect(karte.element.querySelectorAll('app-ausschnitt span')).toHaveLength(1);
    expect(karte.element.querySelector('a')?.getAttribute('href')).toBe(
      '/dokumente/7?seite=2&stelle=14-27',
    );

    // Ohne Bild bleibt der Text.
    bild.dispatchEvent(new Event('error'));
    await karte.zeichne();
    expect(karte.element.querySelector('mark')?.textContent).toBe('198/215/08154');
  });

  it('bestätigt mit einem Tipp und behält den Fokus', async () => {
    const karte = await zeige({}, false);
    http.expectNone('/api/dokumente/7/seiten/2');
    document.body.append(karte.element);
    karte.druecke('Bestätigen');
    const anfrage = http.expectOne('/api/dokumente/7/fakten/k1/pruefung');
    expect(anfrage.request.method).toBe('PUT');
    expect(anfrage.request.body).toEqual({ wert: '198/215/08154' });
    anfrage.flush(null);
    await karte.zeichne();
    expect(veraltet).toHaveBeenCalledOnce();
    expect(document.activeElement?.textContent).toBe('Bestätigt.');

    gezeigt.set({ ...fakt, pruefung: 'MENSCH' });
    await karte.zeichne();
    expect(karte.element.textContent).toContain('Geprüft');
    expect(karte.knoepfe()).toEqual(['Berichtigen', 'Gehört jemand anderem']);
    karte.element.remove();
  });

  it('nennt beim Berichtigen den Grund, wenn etwas nicht geht', async () => {
    const karte = await zeige({ art: 'IBAN', wert: 'DE89 3704 0044 0532 0130 01' });
    // Mit falscher Prüfziffer kann der Wert nicht stimmen.
    expect(karte.knoepfe()).toEqual(['Berichtigen', 'Gehört jemand anderem', 'Kopieren']);
    karte.druecke('Berichtigen');
    await karte.zeichne();
    const feld = karte.element.querySelector('input')!;
    expect(feld.value).toBe('DE89 3704 0044 0532 0130 01');
    karte.druecke('Speichern');
    http
      .expectOne('/api/dokumente/7/fakten/k1/pruefung')
      .flush(
        { text: { schluessel: 'fakt.fehler.pruefziffer' } },
        { status: 400, statusText: '400' },
      );
    await karte.zeichne();
    expect(karte.element.querySelector('[role=alert]')?.textContent).toContain('Prüfziffer');

    feld.value = 'DE89 3704 0044 0532 0130 00';
    karte.druecke('Speichern');
    const anfrage = http.expectOne('/api/dokumente/7/fakten/k1/pruefung');
    expect(anfrage.request.body).toEqual({ wert: 'DE89 3704 0044 0532 0130 00' });
    anfrage.flush(null);
    await karte.zeichne();
    expect(karte.element.querySelector('form')).toBeNull();
    expect(veraltet).toHaveBeenCalledOnce();
  });

  it('ordnet eine Nummer anderen Personen zu, anderswo nur auf Wunsch', async () => {
    const karte = await zeige({ pruefung: 'TEXT', vomBild: false }, false);
    expect(karte.knoepfe()).toEqual(['Gehört jemand anderem']);
    karte.druecke('Gehört jemand anderem');
    await karte.zeichne();
    http.expectOne('/api/personen/namen').flush([
      { id: 'p1', name: 'Erika Muster' },
      { id: 'p2', name: 'Max Muster' },
    ]);
    http
      .expectOne('/api/dokumente/7/fakten/k1/gleiche')
      .flush({ anzahl: 5, titel: ['Bescheid 2024', 'Bescheid 2023', 'Bescheid 2022'] });
    await karte.zeichne();
    await karte.zeichne();
    const feld = (name: string) =>
      [...karte.element.querySelectorAll('label')]
        .find((l) => l.textContent?.includes(name))!
        .querySelector('input')!;
    expect(karte.element.textContent).toContain('Auch in 5 weiteren Dokumenten');
    expect(karte.element.textContent).toContain('Bescheid 2022 und 2 weitere');
    expect(karte.element.textContent).not.toContain('Wie von selbst erkannt');
    expect(feld('5 weiteren').checked).toBe(false);

    feld('Erika').click();
    await karte.zeichne();
    feld('Niemandem').click();
    await karte.zeichne();
    // Beides zusammen geht nicht.
    expect(feld('Erika').checked).toBe(false);
    feld('Max').click();
    await karte.zeichne();
    feld('Erika').click();
    await karte.zeichne();
    expect(feld('Niemandem').checked).toBe(false);
    karte.druecke('Speichern');
    const anfrage = http.expectOne('/api/dokumente/7/fakten/k1/inhaber');
    expect(anfrage.request.body).toEqual({ wem: 'PERSONEN', personen: ['p2', 'p1'] });
    anfrage.flush(null);
    await karte.zeichne();
    expect(karte.element.querySelector('form')).toBeNull();
    expect(karte.element.textContent).toContain('Zugeordnet.');
    expect(veraltet).toHaveBeenCalledOnce();
  });

  it('nur Nummern gehören jemandem', async () => {
    const karte = await zeige({ art: 'BETRAG', wert: '10 EUR', pruefung: 'TEXT', vomBild: false });
    expect(karte.knoepfe()).toEqual(['Kopieren']);
  });

  it('bietet bei sicherem Text nichts zum Prüfen an', async () => {
    const karte = await zeige({ pruefung: 'TEXT', vomBild: false, fremd: true, personen: [] });
    http.expectNone('/api/dokumente/7/seiten/2');
    expect(karte.knoepfe()).toEqual(['Zuordnen', 'Kopieren']);
    expect(karte.element.textContent).toContain('Gehört jemand anderem');
  });
});

it('der Ausschnitt bleibt auf der Seite', () => {
  expect(umgebung({ links: 26, oben: 20, breite: 14, hoehe: 2 }, 2)).toEqual({
    links: 10.5,
    oben: 18,
    breite: 45,
    hoehe: 6,
  });
  expect(umgebung({ links: 90, oben: 99, breite: 10, hoehe: 1 }, 1)).toEqual({
    links: 55,
    oben: 97,
    breite: 45,
    hoehe: 3,
  });
  expect(umgebung({ links: 2, oben: 0, breite: 96, hoehe: 1 }, 1).breite).toBe(100);
});
