import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Zugang } from '../anmeldung/zugang';
import { Anmeldedienst } from './anmeldedienst';

describe('Anmeldedienst', () => {
  const erika = { id: 'e', name: 'Erika', anmeldename: 'erika', rolle: 'NUTZER' };

  async function starte(
    ansicht: typeof Anmeldedienst | typeof Zugang,
    stand: object,
    adresse = '/',
  ) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    TestBed.inject(Location).replaceState(adresse);
    const http = TestBed.inject(HttpTestingController);
    const geladen = TestBed.inject(Anmeldung).lade();
    http.expectOne('/api/anmeldung').flush({ eingerichtet: true, ...stand });
    await geladen;
    const komponente = TestBed.createComponent<Anmeldedienst | Zugang>(ansicht);
    await komponente.whenStable();
    return { komponente, http, seite: komponente.nativeElement as HTMLElement };
  }

  const linkZumDienst = (seite: HTMLElement) =>
    seite.querySelector<HTMLAnchorElement>('a[href*="/api/anmeldung/anbieter"]');

  it('fehlt ganz, wenn keiner angegeben ist', async () => {
    const einstellungen = await starte(Anmeldedienst, { person: erika });
    expect(einstellungen.seite.textContent?.trim()).toBe('');
    TestBed.resetTestingModule();

    const { seite } = await starte(Zugang, {});
    expect(linkZumDienst(seite)).toBeNull();
    expect(seite.querySelector('[role=status]')).toBeNull();
  });

  it('steht bei der Anmeldung und führt danach auf dieselbe Seite zurück', async () => {
    const { seite } = await starte(
      Zugang,
      { anbieter: { name: 'Keycloak' } },
      '/dokumente/12?seite=2&anbieter=unbekannt',
    );

    expect(seite.querySelector('[role=status]')?.textContent).toContain(
      'Mit deiner Anmeldung bei Keycloak ist hier kein Konto verknüpft.',
    );
    expect(linkZumDienst(seite)?.textContent?.trim()).toBe('Anmelden mit Keycloak');
    expect(linkZumDienst(seite)?.getAttribute('href')).toBe(
      '/api/anmeldung/anbieter?ziel=%2Fdokumente%2F12%3Fseite%3D2',
    );
    expect(TestBed.inject(Location).path()).toBe('/dokumente/12?seite=2');
  });

  it('zeigt bei einem erfundenen Ergebnis nichts an', async () => {
    const { seite } = await starte(
      Zugang,
      { anbieter: { name: 'Keycloak' } },
      '/?anbieter=constructor',
    );
    expect(seite.querySelector('[role=status]')).toBeNull();
  });

  it('löst die Verknüpfung', async () => {
    const { komponente, http, seite } = await starte(
      Anmeldedienst,
      { person: erika, anbieter: { name: 'Keycloak', verknuepftAm: '2026-12-27T10:00:00Z' } },
      '/einstellungen?anbieter=verknuepft',
    );
    expect(seite.querySelector('[role=status]')?.textContent).toBe(
      'Dein Konto ist jetzt mit Keycloak verknüpft.',
    );

    seite.querySelector('button')!.click();
    http.expectOne({ method: 'DELETE', url: '/api/ich/anbieter' }).flush(null);
    await vi.waitFor(() =>
      http
        .expectOne('/api/anmeldung')
        .flush({ eingerichtet: true, person: erika, anbieter: { name: 'Keycloak' } }),
    );
    await vi.waitFor(async () => {
      await komponente.whenStable();
      expect(seite.querySelector('[role=status]')?.textContent).toContain('ist gelöst');
    });
    expect(seite.textContent).toContain('Mit Keycloak verknüpfen');
  });
});
