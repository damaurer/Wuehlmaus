import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { OriginalAbschnitt } from './original-abschnitt';

describe('OriginalAbschnitt', () => {
  const unbekannt = { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false };
  const aufruf = { method: 'PUT', url: '/api/dokumente/7/original' };

  async function starte(original: object) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    const ansicht = TestBed.createComponent(OriginalAbschnitt, {
      bindings: [inputBinding('nummer', () => 7), inputBinding('original', () => original)],
    });
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll<HTMLElement>('button, label')]
        .find((k) => k.textContent?.trim() === name)!
        .click();
      ansicht.detectChanges();
    };
    return { ansicht, seite, http: TestBed.inject(HttpTestingController), klicke };
  }

  it('fragt bei unklarer Herkunft, ob es Papier gibt', async () => {
    const { seite, http, klicke } = await starte({ ...unbekannt, fragen: true });
    expect(seite.textContent).toContain('Gibt es dieses Dokument auch auf Papier?');
    await klicke('Nein, nur digital');
    expect(http.expectOne(aufruf).request.body).toEqual({
      zustand: 'NUR_DIGITAL',
      ort: undefined,
    });
  });

  it('bestätigt den gewählten Ort', async () => {
    const { ansicht, seite, http, klicke } = await starte(unbekannt);
    expect(seite.textContent).toContain('Ort nicht erfasst');
    await klicke('Ablageort angeben');
    http.expectOne('/api/orte').flush([
      { id: 'h', name: 'Zuhause', art: 'ORT' },
      { id: 'k', elternId: 'h', name: 'Keller', art: 'RAUM' },
      { id: 'o', elternId: 'h', name: 'Ordner 5', art: 'ORDNER' },
    ]);
    await ansicht.whenStable();
    const auswahl = seite.querySelector('select')!;
    expect([...auswahl.options].map((o) => o.text.trim())).toEqual([
      'Bitte wählen',
      'Zuhause',
      'Keller, Zuhause',
      'Ordner 5, Zuhause',
    ]);
    auswahl.value = 'o';
    await klicke('Speichern');
    expect(http.expectOne(aufruf).request.body).toEqual({ zustand: 'BESTAETIGT', ort: 'o' });
  });

  it('bestätigt mit einem Tippen, dass es am vorgesehenen Platz liegt', async () => {
    const { seite, http, klicke } = await starte({
      ...unbekannt,
      zustand: 'ZUGEWIESEN',
      ortId: 'o',
      ort: ['Zuhause', 'Ordner 5'],
    });
    expect(seite.textContent).toContain('Zuhause › Ordner 5, noch nicht bestätigt');
    await klicke('Liegt dort');
    expect(http.expectOne(aufruf).request.body).toEqual({ zustand: 'BESTAETIGT', ort: 'o' });
  });

  it('nennt, wer es wann bestätigt hat, und dass es den Ort nicht mehr gibt', async () => {
    const { seite } = await starte({
      zustand: 'BESTAETIGT',
      fragen: false,
      ortId: 'x',
      ort: ['Zuhause', 'Ordner 5'],
      ortEntfernt: true,
      bestaetigtVon: 'Erika',
      bestaetigtAm: '2026-01-02T10:00:00Z',
    });
    expect(seite.textContent).toContain('Zuhause › Ordner 5 (diesen Ort gibt es nicht mehr)');
    expect(seite.textContent).toContain('Bestätigt von Erika am 2. Januar 2026');
  });
});
