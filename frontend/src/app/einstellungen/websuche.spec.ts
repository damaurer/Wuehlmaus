import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { wortlaut } from '../sprache/wortlaut.testhilfe';
import { Websuche } from './websuche';

describe('Websuche', () => {
  const nie = { suchen: 0, mitTreffern: 0, ohneTreffer: 0, gescheitert: 0 };
  const eigene = {
    anbieter: 'SEARXNG',
    adresse: 'http://websuche:8080',
    schluesselHinterlegt: false,
    verlaesslichkeit: { suchen: 12, mitTreffern: 9, ohneTreffer: 1, gescheitert: 2 },
  };

  async function starte(stand: object) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Websuche);
    ansicht.detectChanges();
    http.expectOne('/api/websuche').flush(stand);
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
    };
  }

  it('ist aus und schlägt beim Einrichten die eigene Suche vor', async () => {
    const { seite, http, klicke } = await starte({
      schluesselHinterlegt: false,
      verlaesslichkeit: nie,
    });
    expect(seite.textContent).toContain('Die Websuche ist aus.');

    await klicke('Websuche einrichten');
    await klicke('Speichern');

    expect(http.expectOne({ method: 'PUT', url: '/api/websuche' }).request.body).toEqual({
      anbieter: 'SEARXNG',
      adresse: 'http://websuche:8080',
      schluessel: undefined,
      bestaetigt: false,
    });
  });

  it('verlangt für Brave Schlüssel und Bestätigung', async () => {
    const { ansicht, seite, http, klicke } = await starte(eigene);
    await klicke('Websuche ändern');
    seite.querySelector<HTMLInputElement>('input[value=BRAVE]')!.click();
    await ansicht.whenStable();
    expect(seite.querySelector('input[name=adresse]')).toBeNull();
    const schluessel = seite.querySelector<HTMLInputElement>('input[name=schluessel]')!;
    expect(schluessel.required).toBe(true);
    schluessel.value = 'erfunden';

    await klicke('Speichern');
    http
      .expectOne({ method: 'PUT', url: '/api/websuche' })
      .flush(
        { text: wortlaut('Suchtexte gehen dann an Brave.') },
        { status: 409, statusText: 'Conflict' },
      );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('input[name=bestaetigt]')).not.toBeNull();
    });
    seite.querySelector<HTMLInputElement>('input[name=bestaetigt]')!.click();
    await klicke('Speichern');

    expect(http.expectOne({ method: 'PUT', url: '/api/websuche' }).request.body).toMatchObject({
      anbieter: 'BRAVE',
      schluessel: 'erfunden',
      bestaetigt: true,
    });
  });

  it('zeigt, wie verlässlich die Suche ist, und probiert sie nur auf Wunsch aus', async () => {
    const { ansicht, seite, http, klicke } = await starte(eigene);
    expect(seite.textContent).toContain(
      '12 Suchen, davon 9 mit Treffern, 1 ohne und 2 gescheitert',
    );
    http.expectNone('/api/websuche/probe');

    await klicke('Suche ausprobieren');
    http.expectOne('/api/websuche/probe').flush({ treffer: 8 });
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=status]')?.textContent).toContain('8 Treffer');
    });
  });
});
