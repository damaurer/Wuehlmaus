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

const blatt = (nummer: number, titel: string, ordner: string, zustand = 'ZUGEWIESEN') => ({
  id: `d${nummer}`,
  nummer,
  titel,
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  besitzer: ['Erika'],
  original: {
    zustand,
    fragen: false,
    ortId: `o-${ordner}`,
    ort: ['Zuhause', ordner],
    ortEntfernt: false,
  },
});
const bescheid = blatt(7, 'Bescheid', 'Steuern 2026');
const beleg = blatt(8, 'Beleg', 'Steuern 2026', 'VORGESCHLAGEN');
const auszug = blatt(9, 'Kontoauszug', 'Bank');
const liste = { anzahl: 3, dokumente: [auszug, bescheid, beleg] };
const leer = { anzahl: 0, dokumente: [] };

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Abheften', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const benannt = (name: string) =>
    [...seite().querySelectorAll<HTMLElement>('button, input')].find(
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

  async function beantworte(
    adresse: string,
    antwort: object | null,
    status = 200,
  ): Promise<TestRequest> {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage;
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
    document.body.append(rahmen.nativeElement);
    await TestBed.inject(Router).navigateByUrl('/eingang/abheften');
  });

  it('zeigt das Papier nach Ordnern und druckt es als Laufzettel', async () => {
    await beantworte('/api/abheften', { ...liste, anzahl: 250 });
    expect(text('h2')).toEqual(['Zuhause › Bank', 'Zuhause › Steuern 2026']);
    expect(text('h3')).toEqual(['Kontoauszug', 'Bescheid', 'Beleg']);
    expect(text('.meldung [role=status]')).toEqual([
      '250 Dokumente sind noch abzuheften. Hier stehen die ersten 3.',
    ]);
    expect(text('li').map((zeile) => zeile?.includes('noch ein Vorschlag'))).toEqual([
      false,
      false,
      true,
    ]);
    const drucke = vi.spyOn(window, 'print').mockImplementation(() => undefined);
    await klicke('Laufzettel drucken');
    expect(drucke).toHaveBeenCalledOnce();
    drucke.mockRestore();
  });

  it('bestätigt einen ganzen Ordner und jedes an seinem Platz', async () => {
    await beantworte('/api/abheften', liste);
    await klicke('Alle für Zuhause › Steuern 2026 auswählen');
    expect(text('.auswahl label')).toEqual(['2 ausgewählt']);
    await klicke('Auswählen: Kontoauszug');
    await klicke('Liegt dort: alle ausgewählten');
    const anfrage = await beantworte('/api/abheften', null, 204);
    expect(anfrage.request.body).toEqual({
      dokumente: [
        { nummer: 9, ort: 'o-Bank' },
        { nummer: 7, ort: 'o-Steuern 2026' },
        { nummer: 8, ort: 'o-Steuern 2026' },
      ],
      zustand: 'BESTAETIGT',
    });
    await beantworte('/api/abheften', leer);
    expect(text('.meldung [role=status]')).toEqual([
      'Bestätigt, 3 Dokumente liegen an ihrem Platz. Gerade ist nichts abzuheften.',
    ]);
    expect(document.activeElement?.className).toBe('meldung');
    expect(benannt('Laufzettel drucken')).toBeUndefined();

    await klicke('Papier zu allen Dokumenten zeigen');
    await beantworte('/api/abheften?alle=true', liste);
  });

  it('merkt sich einen anderen Platz und was vernichtet ist', async () => {
    await beantworte('/api/abheften', liste);
    await klicke('Auswählen: Bescheid');
    await klicke('Anderer Platz: alle ausgewählten');
    await beantworte('/api/orte', [
      { id: 'h', name: 'Zuhause', art: 'ORT' },
      { id: 'k', elternId: 'h', name: 'Kiste', art: 'KISTE' },
    ]);
    seite().querySelector('select')!.value = 'k';
    await klicke('Liegt dort');
    const woanders = await beantworte('/api/abheften', null, 204);
    expect(woanders.request.body).toEqual({
      dokumente: [{ nummer: 7, ort: 'k' }],
      zustand: 'BESTAETIGT',
    });
    await beantworte('/api/abheften', { anzahl: 2, dokumente: [auszug, beleg] });
    expect(seite().querySelector('form')).toBeNull();

    await klicke('Auswählen: Beleg');
    await klicke('Vernichtet: alle ausgewählten');
    const vernichtet = await beantworte('/api/abheften', null, 204);
    expect(vernichtet.request.body).toEqual({ dokumente: [{ nummer: 8 }], zustand: 'VERNICHTET' });
  });

  it('sagt, wenn jemand schneller war, und lädt neu', async () => {
    await beantworte('/api/abheften', liste);
    await klicke('Liegt dort: Bescheid');
    const grund = { text: { schluessel: 'abheften.fehler.inzwischenGeaendert' } };
    await beantworte('/api/abheften', grund, 412);
    await beantworte('/api/abheften', { anzahl: 1, dokumente: [auszug] });
    expect(text('.meldung [role=alert]')[0]).toContain('Inzwischen hat jemand etwas anderes');
    expect(text('h3')).toEqual(['Kontoauszug']);
  });
});
