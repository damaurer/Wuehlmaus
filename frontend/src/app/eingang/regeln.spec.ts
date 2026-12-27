import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Regeln } from './regeln';

const kategorie = {
  id: 'r1',
  absender: 'Stadtwerke',
  art: 'Rechnung',
  wirkung: 'KATEGORIE',
  kategorie: 'Energie',
  zustand: 'WIRKT',
  vonHand: false,
  gelerntAus: 12,
};
const besitz = {
  id: 'r2',
  absender: 'Sportverein',
  wirkung: 'BESITZ',
  besitzerId: 'p1',
  besitzer: 'Erika',
  zustand: 'UNEINIG',
  vonHand: false,
  gelerntAus: 13,
};

describe('Regeln', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<Regeln>;
  const seite = () => ansicht.nativeElement as HTMLElement;
  const eintraege = () =>
    [...seite().querySelectorAll('li')].map((e) =>
      [...e.querySelectorAll('h2, p')].map((teil) => teil.textContent?.trim()).join(' '),
    );
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    )!;

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    ansicht.detectChanges();
  }

  async function beantworte(adresse: string, antwort: object | null, status = 200) {
    const anfrage = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne(adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage.request;
  }

  async function starte(...regeln: object[]) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    ansicht = TestBed.createComponent(Regeln);
    await beantworte('/api/regeln', regeln);
    await beantworte('/api/personen/namen', [
      { id: 'p1', name: 'Erika' },
      { id: 'p2', name: 'Max' },
    ]);
    await beantworte('/api/kategorien', ['Bank', 'Energie']);
  }

  it('zeigt, was gelernt ist und was gerade nicht wirkt', async () => {
    await starte(kategorie, besitz);
    expect(eintraege()[0]).toContain('Stadtwerke Rechnung Kategorie: Energie');
    expect(eintraege()[0]).toContain('Gelernt aus Dokument 12');
    expect(eintraege()[0]).not.toContain('Wirkt gerade nicht');
    expect(eintraege()[1]).toContain('Sportverein Alle Dokumente Gehört Erika');
    expect(eintraege()[1]).toContain('Wirkt gerade nicht');
  });

  it('sagt, wenn es keine gibt', async () => {
    await starte();
    expect(seite().querySelector('[role=status]')?.textContent?.trim()).toBe(
      'Es gibt noch keine Regeln.',
    );
  });

  it('ändert die Kategorie, auf Wunsch für alle Dokumente des Absenders', async () => {
    await starte(kategorie);
    knopf('Ändern: Stadtwerke, Kategorie: Energie').click();
    await zeichne();
    const auswahl = seite().querySelector('select')!;
    expect(auswahl.value).toBe('Energie');
    auswahl.value = 'Bank';
    seite().querySelector<HTMLInputElement>('input[type=checkbox]')!.click();
    knopf('Speichern').click();
    const anfrage = await beantworte('/api/regeln/r1', null, 204);
    expect(anfrage.body).toEqual({ kategorie: 'Bank', alleArten: true });
    await beantworte('/api/regeln', [{ ...kategorie, kategorie: 'Bank', vonHand: true }]);
    expect(eintraege()[0]).toContain('Kategorie: Bank');
    expect(eintraege()[0]).toContain('Von Hand festgelegt');
    expect(seite().querySelector('form')).toBeNull();
  });

  it('ändert den Besitzer auf gemeinsam', async () => {
    await starte(besitz);
    knopf('Ändern: Sportverein, Gehört Erika').click();
    await zeichne();
    const auswahl = seite().querySelector('select')!;
    expect(auswahl.value).toBe('p1');
    auswahl.value = 'gemeinsam';
    knopf('Speichern').click();
    const anfrage = await beantworte('/api/regeln/r2', null, 204);
    expect(anfrage.body).toEqual({ gemeinsam: true });
  });

  it('schaltet ab und wieder ein', async () => {
    await starte(kategorie);
    knopf('Abschalten: Stadtwerke, Kategorie: Energie').click();
    expect((await beantworte('/api/regeln/r1/aktiv', null, 204)).body).toEqual({ aktiv: false });
    await beantworte('/api/regeln', [{ ...kategorie, zustand: 'ABGESCHALTET' }]);
    expect(eintraege()[0]).toContain('Abgeschaltet');
    knopf('Einschalten: Stadtwerke, Kategorie: Energie').click();
    expect((await beantworte('/api/regeln/r1/aktiv', null, 204)).body).toEqual({ aktiv: true });
  });
});
