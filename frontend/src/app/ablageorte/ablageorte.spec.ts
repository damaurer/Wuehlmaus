import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Ablageorte } from './ablageorte';

describe('Ablageorte', () => {
  const haus = { id: 'h', name: 'Zuhause', art: 'ORT' };
  const raum = { id: 'r', elternId: 'h', name: 'Arbeitszimmer', art: 'RAUM' };
  const schrank = { id: 's', elternId: 'r', name: 'Schrank 2', art: 'SCHRANK' };

  async function starte(orte: unknown[] = [haus, raum, schrank]) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Ablageorte);
    ansicht.detectChanges();
    http.expectOne('/api/orte').flush(orte);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) =>
          [
            k.getAttribute('aria-label'),
            k.querySelector('bdi')?.textContent,
            k.textContent?.trim(),
          ].includes(name),
        )!
        .click();
      ansicht.detectChanges();
      // Bei einem gewählten Ort steht auch, was dorthin gehört.
      http.match('/api/papierregeln').forEach((anfrage) => anfrage.flush([]));
      await ansicht.whenStable();
    };
    return { ansicht, seite, http, klicke };
  }

  it('beginnt mit dem äußersten Ort', async () => {
    const { seite, http, klicke } = await starte([]);
    expect(seite.textContent).toContain('Es gibt noch keinen Ablageort');
    await klicke('Ablageort anlegen');
    seite.querySelector<HTMLInputElement>('input[name=name]')!.value = 'Zuhause';
    await klicke('Ablageort speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/orte' }).request.body).toEqual({
      elternId: undefined,
      name: 'Zuhause',
      art: 'ORT',
    });
  });

  it('zeigt, was worin liegt, und schlägt vor, was hineinkommt', async () => {
    const { seite, http, klicke } = await starte();
    expect(seite.querySelector('ul ul ul bdi')?.textContent).toBe('Schrank 2');
    await klicke('Schrank 2');
    await klicke('In Schrank 2 anlegen');
    expect(seite.querySelector('select')?.value).toBe('ORDNER');
    seite.querySelector<HTMLInputElement>('input[name=name]')!.value = 'Ordner 5';
    await klicke('Ablageort speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/orte' }).request.body).toEqual({
      elternId: 's',
      name: 'Ordner 5',
      art: 'ORDNER',
    });
  });

  it('entfernt einen Ort mit Dokumenten erst nach einer Rückfrage', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Schrank 2');
    await klicke('Schrank 2 entfernen');
    const adresse = { method: 'POST', url: '/api/orte/s/entfernung' };
    const erster = http.expectOne(adresse);
    expect(erster.request.body).toEqual({ bestaetigt: false });
    erster.flush(
      {
        text: { schluessel: 'ort.fehler.inVerwendung', werte: { name: 'Schrank 2', anzahl: 3 } },
      },
      { status: 409, statusText: 'Conflict' },
    );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('.hinweis')?.textContent).toContain('Originale von 3 Dokumenten');
    });
    await klicke('Trotzdem entfernen');
    expect(http.expectOne(adresse).request.body).toEqual({ bestaetigt: true });
  });
});
