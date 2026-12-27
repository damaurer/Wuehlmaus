import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Anmeldung, sitzungBeobachten } from './anmeldung';

describe('Anmeldung', () => {
  const erika = { id: 'e', name: 'Erika', anmeldename: 'erika', rolle: 'VERWALTER' };

  async function starte() {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([sitzungBeobachten])),
        provideHttpClientTesting(),
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const anmeldung = TestBed.inject(Anmeldung);
    const geladen = anmeldung.lade();
    http.expectOne('/api/anmeldung').flush({ eingerichtet: true, person: erika });
    await geladen;
    return { http, anmeldung };
  }

  it('liest die Rolle neu, wenn etwas nicht mehr erlaubt ist', async () => {
    const { http, anmeldung } = await starte();
    for (const adresse of ['/api/personen', '/api/gruppen']) {
      TestBed.inject(HttpClient)
        .get(adresse)
        .subscribe({ error: () => undefined });
      http.expectOne(adresse).flush(null, { status: 403, statusText: 'Forbidden' });
    }
    // Mehrere Absagen auf einmal ergeben nur eine Nachfrage.
    http
      .expectOne('/api/anmeldung')
      .flush({ eingerichtet: true, person: { ...erika, rolle: 'NUTZER' } });
    await vi.waitFor(() => expect(anmeldung.person()?.rolle).toBe('NUTZER'));
    expect(anmeldung.schritt()).toBe('fertig');
  });

  it('bleibt beim bisherigen Stand, solange sich nichts geändert hat', async () => {
    const { http, anmeldung } = await starte();
    const vorher = anmeldung.person();
    const fertig = anmeldung.frischeAuf();
    http.expectOne('/api/anmeldung').flush({ eingerichtet: true, person: { ...erika } });
    await fertig;
    expect(anmeldung.person()).toBe(vorher);
  });
});
