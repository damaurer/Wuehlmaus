import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  type TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';
import { QrLeser, nummerAus } from './qr-leser';

const orte = [
  { id: 'h', nummer: 1, name: 'Zuhause', art: 'ORT' },
  { id: 'o', nummer: 17, elternId: 'h', name: 'Steuern', art: 'ORDNER' },
  { id: 'k', nummer: 18, elternId: 'h', name: 'Garantien', art: 'KISTE' },
  { id: 'r', nummer: 19, elternId: 'o', name: 'Belege', art: 'REGISTER' },
];

const blatt = (nummer: number, titel: string, zustand: string, ortId: string, ort: string[]) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  besitzer: ['Erika'],
  original: { zustand, fragen: false, ortId, ort, ortEntfernt: false },
});
const ordner = ['Zuhause', 'Steuern'];
const inhalt = {
  ort: orte[1],
  pfad: ordner,
  liegtHier: {
    gesamt: 60,
    dokumente: [blatt(5, 'Beleg', 'BESTAETIGT', 'r', [...ordner, 'Belege'])],
  },
  fehltNoch: {
    anzahl: 2,
    dokumente: [
      blatt(7, 'Bescheid', 'ZUGEWIESEN', 'o', ordner),
      blatt(8, 'Quittung', 'ZUGEWIESEN', 'r', [...ordner, 'Belege']),
    ],
  },
  weitere: 3,
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Etiketten', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const leser = { ausFoto: vi.fn(), ausVideo: vi.fn() };
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const benannt = (name: string) =>
    [...seite().querySelectorAll<HTMLElement>('button, input, a')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    );

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function klicke(name: string) {
    benannt(name)!.click();
    await zeichne();
  }

  async function beantworte(adresse: string, antwort: object | null, status = 200) {
    const anfrage: TestRequest = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage;
  }

  async function fotografiere(gelesen: string | undefined) {
    leser.ausFoto.mockResolvedValueOnce(gelesen);
    const feld = seite().querySelector<HTMLInputElement>('input[type=file]')!;
    Object.defineProperty(feld, 'files', { value: [new Blob()], configurable: true });
    feld.dispatchEvent(new Event('change'));
    await zeichne();
  }

  async function oeffne(adresse: string) {
    await TestBed.inject(Router).navigateByUrl(adresse);
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter(routes),
        { provide: QrLeser, useValue: leser },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
    document.body.append(rahmen.nativeElement);
  });

  it('erkennt nur eigene Etiketten, egal unter welcher Adresse gedruckt', () => {
    expect(nummerAus('http://192.168.1.5:8480/ablageorte/17')).toBe(17);
    expect(nummerAus('https://wuehlmaus.local/ablageorte/17')).toBe(17);
    for (const fremd of [
      'https://example.com/',
      'https://example.com/ablageorte/17/mehr',
      'https://example.com/?x=/ablageorte/17',
      'javascript:alert(1)//x/ablageorte/17',
      '17',
    ]) {
      expect(nummerAus(fremd), fremd).toBeUndefined();
    }
  });

  it('stellt aus den gewählten Orten ein PDF zusammen', async () => {
    await oeffne('/ablageorte/etiketten?ort=19');
    await beantworte('/api/orte', orte);
    expect(benannt('1 Etikett herunterladen')?.getAttribute('href')).toBe(
      '/api/orte/etiketten?ort=19&ngsw-bypass',
    );
    await klicke('Alle Ordner und Kisten wählen');
    expect(benannt('2 Etiketten herunterladen')?.getAttribute('href')).toBe(
      '/api/orte/etiketten?ort=17,18&ngsw-bypass',
    );
    expect(text('.hinweis')[0]).toContain('nur dieses Gerät');
    await klicke('Auswahl aufheben');
    expect(seite().querySelector('a[download]')).toBeNull();
  });

  it('zeigt nach dem Scan den Inhalt und bestätigt nur angekreuzte Blätter', async () => {
    await oeffne('/ablageorte/17');
    await beantworte('/api/orte/17/inhalt?seite=0', inhalt);
    await beantworte('/api/orte', orte);
    expect(text('h1')).toEqual(['Steuern']);
    expect(text('h3')).toEqual(['Bescheid', 'Quittung', 'Beleg']);
    expect(text('section .neben').at(-1)).toContain('in Belege');
    expect(text('section').join()).toContain('60 Dokumente von dir');
    expect(text('nav span')).toEqual(['Teil 1 von 2']);
    expect(benannt('Belege')?.getAttribute('href')).toBe('/ablageorte/19');

    await klicke('Auswählen: Quittung');
    await klicke('1 Blatt liegt jetzt hier');
    const anfrage = await beantworte('/api/abheften', null, 204);
    expect(anfrage.request.body).toEqual({
      dokumente: [{ nummer: 8, ort: 'r' }],
      zustand: 'BESTAETIGT',
    });
    await beantworte('/api/orte/17/inhalt?seite=0', inhalt);
    expect(text('.meldung [role=status]')[0]).toContain('ein Dokument liegt an seinem Platz');
    expect(document.activeElement?.className).toBe('meldung');

    await klicke('3 weitere Dokumente zeigen');
    await beantworte('/api/orte/17/inhalt?alle=true&seite=0', { ...inhalt, weitere: 0 });
    expect(text('section').join()).toContain('60 Dokumente liegen hier');
  });

  it('sagt bei einem alten Etikett, dass es den Ort nicht mehr gibt', async () => {
    await oeffne('/ablageorte/4711');
    await beantworte('/api/orte/4711/inhalt?seite=0', {}, 404);
    expect(text('[role=alert]')).toEqual(['Diesen Ablageort gibt es nicht oder nicht mehr.']);
  });

  it('öffnet mit einem Foto den Inhalt, auch ohne Kamera', async () => {
    await oeffne('/ablageorte');
    await beantworte('/api/orte', orte);
    await klicke('Etikett scannen');
    expect(text('app-etikett-leser p')[0]).toContain('Kamera lässt sich hier nicht öffnen');
    await fotografiere(undefined);
    expect(text('app-etikett-leser [role=status]')[0]).toContain('kein Etikett zu erkennen');
    await fotografiere('https://example.com');
    expect(text('app-etikett-leser [role=status]')[0]).toContain('kein Etikett der Wühlmaus');
    await fotografiere('http://alte-adresse/ablageorte/17');
    await beantworte('/api/orte/17/inhalt?seite=0', inhalt);
    expect(text('h1')).toEqual(['Steuern']);
  });

  it('wählt beim Abheften den Ort mit dem Etikett', async () => {
    await oeffne('/eingang/abheften');
    await beantworte('/api/abheften', inhalt.fehltNoch);
    await klicke('Auswählen: Bescheid');
    await klicke('Anderer Platz: alle ausgewählten');
    await beantworte('/api/orte', orte);
    await klicke('Etikett scannen');
    await fotografiere('http://x/ablageorte/999');
    expect(text('app-ortswahl [role=status]')[0]).toContain('gibt es nicht mehr');
    await klicke('Etikett scannen');
    await fotografiere('http://x/ablageorte/18');
    expect(text('app-ortswahl [role=status]')[0]).toBe('Gewählt: Garantien, Zuhause');
    await klicke('Liegt dort');
    const anfrage = await beantworte('/api/abheften', null, 204);
    expect(anfrage.request.body).toEqual({
      dokumente: [{ nummer: 7, ort: 'k' }],
      zustand: 'BESTAETIGT',
    });
  });

  it('liest mit der Kamera, bis ein Etikett zu sehen ist, und schaltet sie dann aus', async () => {
    const halte = vi.fn();
    const strom = { getTracks: () => [{ stop: halte }] };
    vi.stubGlobal('navigator', {
      ...navigator,
      mediaDevices: { getUserMedia: () => Promise.resolve(strom) },
    });
    const spiele = vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue();
    leser.ausVideo
      .mockResolvedValueOnce(undefined)
      .mockResolvedValueOnce('https://example.com')
      .mockResolvedValueOnce('http://x/ablageorte/17');
    await oeffne('/ablageorte');
    await beantworte('/api/orte', orte);
    await klicke('Etikett scannen');
    await beantworte('/api/orte/17/inhalt?seite=0', inhalt);
    expect(halte).toHaveBeenCalled();
    expect(leser.ausVideo).toHaveBeenCalledTimes(3);
    spiele.mockRestore();
    vi.unstubAllGlobals();
  });
});
