import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding, outputBinding, signal, twoWayBinding } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { LoeschAbschnitt } from './loesch-abschnitt';
import { Papierkorb } from './papierkorb';

const bescheid = {
  nummer: 7,
  titel: 'Bescheid',
  notiz: false,
  geloeschtAm: '2026-01-03T10:00:00Z',
  geloeschtVon: 'Erika',
  entferntAm: '2026-02-02T10:00:00Z',
  bleibt: ['Steuer/Bescheid.pdf'],
};

function bediene(ansicht: ComponentFixture<unknown>) {
  const seite = ansicht.nativeElement as HTMLElement;
  return {
    seite,
    http: TestBed.inject(HttpTestingController),
    zeichne: async () => {
      await new Promise((weiter) => setTimeout(weiter));
      ansicht.detectChanges();
    },
    klicke: (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name)!
        .click();
      ansicht.detectChanges();
    },
  };
}

describe('Papierkorb', () => {
  beforeEach(() =>
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    }),
  );

  async function oeffne() {
    const ansicht = TestBed.createComponent(Papierkorb);
    ansicht.detectChanges();
    const alles = bediene(ansicht);
    alles.http.expectOne('/api/papierkorb').flush([bescheid]);
    await alles.zeichne();
    return alles;
  }

  it('fragt vor dem endgültigen Löschen nach und nennt, was liegen bleibt', async () => {
    const { seite, http, zeichne, klicke } = await oeffne();
    expect(seite.textContent).not.toContain('Steuer/Bescheid.pdf');
    klicke('Bescheid endgültig löschen');
    expect(seite.querySelector('.frage')!.textContent).toContain('Steuer/Bescheid.pdf');
    expect(seite.querySelector('.frage')!.textContent).toContain('Sicherung');
    http.expectNone({ method: 'DELETE' });

    expect(document.activeElement).toBe(seite.querySelector('.frage'));

    klicke('Abbrechen');
    expect(seite.querySelector('.frage')).toBeNull();

    klicke('Bescheid endgültig löschen');
    klicke('Endgültig löschen');
    http.expectOne({ method: 'DELETE', url: '/api/papierkorb/7' }).flush(null);
    await zeichne();
    http.expectOne('/api/papierkorb').flush([]);
    await zeichne();
    expect(seite.querySelector('li')).toBeNull();
    expect(seite.textContent).toContain('Der Papierkorb ist leer.');
    expect(document.activeElement).toBe(seite.querySelector('.meldung'));
  });

  it('holt zurück und zeigt, wenn das nicht geht', async () => {
    const { seite, http, zeichne, klicke } = await oeffne();
    klicke('Bescheid zurückholen');
    http
      .expectOne({ method: 'POST', url: '/api/papierkorb/7/wiederherstellung' })
      .flush(null, { status: 500, statusText: 'kaputt' });
    await zeichne();
    http.expectOne('/api/papierkorb').flush([bescheid]);
    await zeichne();
    expect(seite.querySelector('[role=alert] .hinweis')).not.toBeNull();
    expect(seite.querySelectorAll('li')).toHaveLength(1);
  });

  it('legt ein Dokument auf seiner Seite hinein und holt es gleich wieder zurück', async () => {
    const geloescht = signal(false);
    let veraltet = 0;
    const ansicht = TestBed.createComponent(LoeschAbschnitt, {
      bindings: [
        inputBinding('nummer', () => 7),
        inputBinding('bleibt', () => ['Steuer/Bescheid.pdf']),
        twoWayBinding('geloescht', geloescht),
        outputBinding('veraltet', () => veraltet++),
      ],
    });
    ansicht.detectChanges();
    const { seite, http, zeichne, klicke } = bediene(ansicht);
    expect(seite.textContent).toContain('Steuer/Bescheid.pdf');
    klicke('In den Papierkorb legen');
    http.expectOne({ method: 'DELETE', url: '/api/dokumente/7' }).flush(null);
    await zeichne();
    expect(geloescht()).toBe(true);
    klicke('Rückgängig machen');
    http.expectOne({ method: 'POST', url: '/api/papierkorb/7/wiederherstellung' }).flush(null);
    await zeichne();
    expect(geloescht()).toBe(false);
    expect(veraltet).toBe(1);
  });
});
