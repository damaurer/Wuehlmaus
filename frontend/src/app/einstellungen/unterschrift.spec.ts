import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Unterschrift } from './unterschrift';

const ADRESSE = '/api/unterschrift';
const keine = { stand: { lage: 'KEINE' }, verwendungen: [] };
const hinterlegt = {
  stand: { lage: 'BEREIT', seit: '2026-12-20T10:00:00Z' },
  verwendungen: [
    {
      am: '2026-12-21T10:00:00Z',
      text: { schluessel: 'verlauf.unterschrift.abgelegt', werte: {} },
      nummer: 7,
      titel: 'Antrag',
    },
    {
      am: '2026-12-20T11:00:00Z',
      text: { schluessel: 'verlauf.unterschrift.gedruckt', werte: {} },
    },
  ],
};

describe('Meine Unterschrift', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<Unterschrift>;
  const seite = () => ansicht.nativeElement as HTMLElement;
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;

  async function antwortet(method: string, antwort: object | null) {
    const anfrage = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne({ method, url: ADRESSE });
    });
    anfrage.flush(antwort);
    await ansicht.whenStable();
    ansicht.detectChanges();
    return anfrage.request.body;
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    ansicht = TestBed.createComponent(Unterschrift);
  });

  afterEach(() => http.verify());

  it('speichert, was gezeichnet ist', async () => {
    await antwortet('GET', keine);
    expect(seite().querySelector('img')).toBeNull();
    expect(knopf('Speichern').disabled).toBe(true);
    const flaeche = seite().querySelector('canvas')!;
    flaeche.setPointerCapture = () => undefined;
    // Zeichnen kann nur ein echter Browser, siehe browsertest/formular.test.ts.
    flaeche.getContext = () => null;
    flaeche.toDataURL = () => 'data:image/png;base64,AAAA';
    for (const art of ['pointerdown', 'pointermove', 'pointerup']) {
      flaeche.dispatchEvent(new PointerEvent(art, { isPrimary: true, button: 0 }));
    }
    ansicht.detectChanges();
    knopf('Speichern').click();
    expect(await antwortet('PUT', null)).toEqual({ bild: 'AAAA' });
    await antwortet('GET', hinterlegt);
    expect(seite().querySelector('[role=status]')?.textContent).toBe(
      'Deine Unterschrift ist hinterlegt.',
    );
    expect(seite().querySelector('img')?.getAttribute('src')).toContain('/api/unterschrift/bild');
    expect(knopf('Speichern').disabled).toBe(true);
  });

  it('zeigt, wofür sie verwendet wurde, und löscht sie erst nach einer Rückfrage', async () => {
    await antwortet('GET', hinterlegt);
    const zeilen = [...seite().querySelectorAll('li')];
    expect(zeilen[0].querySelector('a')?.getAttribute('href')).toBe('/dokumente/7');
    expect(zeilen[1].textContent).toContain('In einem Dokument, das du nicht mehr sehen kannst');
    knopf('Unterschrift löschen').click();
    ansicht.detectChanges();
    expect(seite().querySelector('.frage')?.textContent).toContain('Abgelegte Fassungen bleiben.');
    knopf('Unterschrift löschen').click();
    await antwortet('DELETE', null);
    await antwortet('GET', keine);
    expect(seite().querySelector('[role=status]')?.textContent).toBe(
      'Deine Unterschrift ist gelöscht.',
    );
  });

  it('sagt, wenn sie sich nicht entschlüsseln lässt', async () => {
    await antwortet('GET', { ...hinterlegt, stand: { ...hinterlegt.stand, lage: 'UNLESBAR' } });
    expect(seite().querySelector('img')).toBeNull();
    expect(seite().textContent).toContain('lässt sich gerade nicht entschlüsseln');
  });
});
