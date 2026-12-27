import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SchreibenAbschnitt } from './schreiben-abschnitt';

describe('Schreiben am Dokument', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<SchreibenAbschnitt>;
  const element = () => ansicht.nativeElement as HTMLElement;
  const wege = () => [...element().querySelectorAll('a')].map((e) => e.getAttribute('href'));

  async function beantworte(url: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne({ method: 'GET', url });
    });
    anfrage.flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    ansicht.detectChanges();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    ansicht = TestBed.createComponent(SchreibenAbschnitt);
    ansicht.componentRef.setInput('nummer', 7);
  });

  afterEach(() => http.verify());

  it('zeigt nichts, wenn kein Schreiben passt', async () => {
    await beantworte('/api/dokumente/7/schreiben', { moeglich: [], abgelegte: [] });
    expect(element().textContent).toBe('');
  });

  it('kündigt den Vertrag, nicht den Nachtrag', async () => {
    await beantworte('/api/dokumente/7/schreiben', {
      moeglich: ['KUENDIGUNG', 'REKLAMATION'],
      vertrag: 4,
      abgelegte: [],
    });
    expect(wege()).toEqual([
      '/dokumente/4/schreiben/kuendigung',
      '/dokumente/7/schreiben/reklamation',
    ]);
  });

  it('verschickt ein abgelegtes Schreiben als Schreiben', async () => {
    const fassung = {
      id: 'f1',
      name: 'Strom Kündigung.pdf',
      groesse: 2048,
      am: '2026-12-26T10:00:00Z',
      loeschbar: true,
      unterschrieben: false,
      schreiben: 'KUENDIGUNG',
    };
    await beantworte('/api/dokumente/7/schreiben', { moeglich: [], abgelegte: [fassung] });
    await beantworte('/api/dokumente/7/versand', []);
    expect(element().textContent).toContain('Abgelegte Schreiben');
    expect(wege()).toContain('/versand/schreiben?dokument=7&art=kuendigung&fassung=f1');
  });
});
