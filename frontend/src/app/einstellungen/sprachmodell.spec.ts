import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Sprachmodell } from './sprachmodell';
import { wortlaut } from '../sprache/wortlaut.testhilfe';

describe('Sprachmodell', () => {
  const leer = { zustand: 'NICHT_EINGESTELLT', testLaeuft: false, schritte: [] };
  const angaben = {
    adresse: 'http://10.0.0.5:8080/v1',
    modell: 'probe',
    schluesselHinterlegt: true,
    ausserhalbBestaetigt: false,
  };

  async function starte(stand: object) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Sprachmodell);
    ansicht.detectChanges();
    http.expectOne('/api/llm').flush(stand);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    return {
      ansicht,
      seite,
      http,
      klicke: async (name: string) => {
        [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === name)!.click();
        await ansicht.whenStable();
      },
      fuelle: (werte: Record<string, string>) => {
        for (const [feld, wert] of Object.entries(werte)) {
          seite.querySelector<HTMLInputElement>(`input[name=${feld}]`)!.value = wert;
        }
      },
    };
  }

  it('verlangt eine Bestätigung, wenn die Adresse außerhalb des Heimnetzes liegt', async () => {
    const { ansicht, seite, http, klicke, fuelle } = await starte(leer);
    await klicke('LLM einstellen');
    fuelle({ adresse: 'https://llm.example', modell: 'probe' });
    expect(seite.querySelector('input[name=bestaetigt]')).toBeNull();

    await klicke('Speichern und testen');
    const erster = http.expectOne({ method: 'PUT', url: '/api/llm' });
    expect(erster.request.body.ausserhalbBestaetigt).toBe(false);
    erster.flush(
      { text: wortlaut('Diese Adresse liegt außerhalb deines Heimnetzes.') },
      { status: 409, statusText: 'Conflict' },
    );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=alert]')?.textContent).toContain('außerhalb');
      expect(seite.querySelector('input[name=bestaetigt]')).not.toBeNull();
    });

    seite.querySelector<HTMLInputElement>('input[name=bestaetigt]')!.click();
    await klicke('Speichern und testen');
    expect(http.expectOne({ method: 'PUT', url: '/api/llm' }).request.body).toEqual({
      adresse: 'https://llm.example',
      modell: 'probe',
      schluessel: undefined,
      ausserhalbBestaetigt: true,
    });
  });

  it('füllt beim Ändern alles außer dem Schlüssel aus', async () => {
    const { seite, klicke } = await starte({ ...leer, zustand: 'BEREIT', angaben });
    await klicke('LLM ändern');
    const werte = [...seite.querySelectorAll('input')].map((feld) => feld.value);
    expect(werte).toEqual([angaben.adresse, angaben.modell, '']);
    expect(seite.querySelector<HTMLInputElement>('input[name=schluessel]')!.required).toBe(false);
  });

  it('zeigt, was mit dem Server geht und was nicht', async () => {
    const { seite } = await starte({
      zustand: 'BEREIT',
      angaben,
      testLaeuft: false,
      getestetAm: '2026-01-02T10:00:00Z',
      schritte: [
        { art: 'ANTWORT', ergebnis: 'GUT', text: wortlaut('Das Modell antwortet.') },
        {
          art: 'TEXTLAENGE',
          ergebnis: 'EINGESCHRAENKT',
          text: wortlaut('Der Server schneidet ab.'),
        },
      ],
    });
    const [antwort, laenge] = [...seite.querySelectorAll('.liste li')];
    expect(antwort.textContent).toMatch(/Antwort:\s+geht/);
    expect(laenge.textContent).toMatch(/Textlänge:\s+eingeschränkt/);
    expect(laenge.textContent).toContain('Der Server schneidet ab.');
  });

  it('nennt den Grund, wenn das LLM nicht erreichbar ist', async () => {
    const problem = 'Unter der Adresse ist kein LLM erreichbar.';
    const { seite } = await starte({
      ...leer,
      zustand: 'NICHT_BEREIT',
      problem: wortlaut(problem),
      angaben,
    });
    expect(seite.querySelector('.warnung')?.textContent).toBe(problem);
  });

  it('sieht während des Tests von selbst nach', async () => {
    const { ansicht, http } = await starte({
      zustand: 'WIRD_GEPRUEFT',
      angaben,
      testLaeuft: true,
      schritte: [],
    });
    http.expectNone('/api/llm');
    await vi.waitFor(
      () => {
        ansicht.detectChanges();
        http.expectOne('/api/llm');
      },
      { timeout: 4_000 },
    );
  });
});
