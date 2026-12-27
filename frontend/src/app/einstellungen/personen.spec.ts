import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Personen } from './personen';

describe('Personen', () => {
  const erika = { id: 'e', name: 'Erika', anmeldename: 'erika', rolle: 'VERWALTER', aktiv: true };
  const max = { id: 'm', name: 'Max', anmeldename: 'max', rolle: 'NUTZER', aktiv: true };

  async function starte() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    void TestBed.inject(Anmeldung).lade();
    http.expectOne('/api/anmeldung').flush({ eingerichtet: true, person: erika });
    const ansicht = TestBed.createComponent(Personen);
    ansicht.detectChanges();
    http.expectOne('/api/personen').flush([erika, max]);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name)!
        .click();
      await ansicht.whenStable();
    };
    return { ansicht, seite, http, klicke };
  }

  it('bietet für das eigene Konto weder Sperren noch Zurücksetzen an', async () => {
    const { seite } = await starte();
    const [eigenes, anderes] = [...seite.querySelectorAll('li')];
    expect(eigenes.querySelectorAll('button')).toHaveLength(0);
    expect(anderes.querySelectorAll('button')).toHaveLength(3);
  });

  it('ändert die Rolle erst nach der Rückfrage', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Max zum Verwalter machen');
    const frage = seite.querySelector('.frage')!;
    expect(frage.textContent).toContain('Auch dir kann Max die Rolle nehmen.');
    expect(document.activeElement === frage || !seite.isConnected).toBe(true);
    await klicke('Abbrechen');
    expect(seite.querySelector('.frage')).toBeNull();

    await klicke('Max zum Verwalter machen');
    await klicke('Zum Verwalter machen');
    const aufruf = http.expectOne({ method: 'PUT', url: '/api/personen/m/rolle' });
    expect(aufruf.request.body).toEqual({ rolle: 'VERWALTER' });
    aufruf.flush(null);
    await vi.waitFor(() => {
      ansicht.detectChanges();
      http.expectOne('/api/personen').flush([erika, { ...max, rolle: 'VERWALTER' }]);
    });
    await ansicht.whenStable();
    expect(seite.querySelector('[role=status]')?.textContent).toContain('Max ist jetzt Verwalter.');
    expect(seite.querySelector('.frage')).toBeNull();

    await klicke('Verwalterrolle entziehen: Max');
    expect(seite.querySelector('.frage')?.textContent).toContain('auch auf angemeldeten Geräten');
    await klicke('Verwalterrolle entziehen');
    expect(http.expectOne('/api/personen/m/rolle').request.body).toEqual({ rolle: 'NUTZER' });
  });

  it('nennt den Grund, wenn sich die Rolle nicht ändern lässt', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Max zum Verwalter machen');
    await klicke('Zum Verwalter machen');
    http
      .expectOne('/api/personen/m/rolle')
      .flush(
        { text: { schluessel: 'konto.fehler.keinVerwalterMehr', werte: {} } },
        { status: 403, statusText: 'Forbidden' },
      );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=status]')?.textContent).toContain(
        'Du bist inzwischen kein Verwalter mehr.',
      );
    });
  });

  it('sperrt und lädt die Liste neu', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Max sperren');
    http.expectOne({ method: 'PUT', url: '/api/personen/m/sperre' }).flush(null);
    await vi.waitFor(() => {
      ansicht.detectChanges();
      http.expectOne('/api/personen').flush([erika, { ...max, aktiv: false }]);
    });
    await ansicht.whenStable();
    expect(seite.querySelector('[role=status]')?.textContent).toContain('Max ist gesperrt');
    await klicke('Max entsperren');
    http.expectOne({ method: 'DELETE', url: '/api/personen/m/sperre' });
  });

  it('legt eine Person als Nutzer an, wenn nichts anderes gewählt ist', async () => {
    const { seite, http, klicke } = await starte();
    await klicke('Person anlegen');
    const werte = { name: 'Moritz', anmeldename: 'moritz', passwort: 'vorläufig 123' };
    for (const [feld, wert] of Object.entries(werte)) {
      seite.querySelector<HTMLInputElement>(`input[name=${feld}]`)!.value = wert;
    }
    await klicke('Konto anlegen');
    expect(http.expectOne({ method: 'POST', url: '/api/personen' }).request.body).toEqual({
      ...werte,
      rolle: 'NUTZER',
    });
  });
});
