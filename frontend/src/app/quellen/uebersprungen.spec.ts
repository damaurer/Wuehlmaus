import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Uebersprungen } from './uebersprungen';

describe('Übersprungene E-Mails', () => {
  const newsletter = {
    id: 'm1',
    absender: 'Laden <neues@example.com>',
    adresse: 'neues@example.com',
    betreff: 'Neues im Herbst',
    gesendetAm: '2026-01-02T09:00:00Z',
    grund: 'NEWSLETTER',
  };
  const zuGross = { id: 'm2', grund: 'ZU_GROSS' };
  const regel = { id: 'r1', adresse: 'bank@example.com', einlesen: true };

  async function starte(emails: object[] = [newsletter, zuGross], adresse = '/u?postfach=q2') {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'u', component: Uebersprungen }]),
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const rahmen = await RouterTestingHarness.create(adresse);
    const seite = rahmen.routeNativeElement as HTMLElement;
    const ruhe = async () => {
      await rahmen.fixture.whenStable();
      rahmen.detectChanges();
    };
    http.expectOne('/api/postfaecher').flush({
      moeglich: true,
      postfaecher: [
        { id: 'q1', adresse: 'erika@example.org' },
        { id: 'q2', adresse: 'verein@example.org' },
      ],
    });
    await vi.waitFor(() => {
      rahmen.detectChanges();
      http.expectOne('/api/postfaecher/q2/absender').flush([regel]);
    });
    http.expectOne('/api/postfaecher/q2/uebersprungen').flush({ emails, weitere: true });
    await ruhe();
    const knopf = (name: string) =>
      [...seite.querySelectorAll('button')].find(
        (k) => (k.getAttribute('aria-label') ?? k.textContent!.trim()) === name,
      );
    const status = () => seite.querySelector('[role=status]')?.textContent;
    return { http, seite, knopf, ruhe, status };
  }

  it('nennen den Grund und lassen sich doch einlesen', async () => {
    const { http, seite, knopf, ruhe, status } = await starte();
    const zeilen = [...seite.querySelectorAll('ul')[0].children].map((z) => z.textContent);
    expect(zeilen[0]).toContain('Neues im Herbst');
    expect(zeilen[0]).toContain('Laden <neues@example.com>');
    expect(zeilen[0]).toContain('Abmeldelink');
    expect(zeilen[1]).toContain('Ohne Betreff');
    expect(zeilen[1]).toContain('Zu groß');
    expect(knopf('„Ohne Betreff“ doch einlesen')).toBeUndefined();
    expect(seite.querySelector<HTMLSelectElement>('select')!.value).toBe('q2');
    expect(seite.querySelector('nav a')?.getAttribute('href')).toBe('/u?postfach=q2&vor=m2');

    knopf('„Neues im Herbst“ doch einlesen')!.click();
    http.expectOne('/api/postfaecher/q2/uebersprungen/m1/einlesen').flush(null);
    await vi.waitFor(() => {
      TestBed.tick();
      http
        .expectOne('/api/postfaecher/q2/uebersprungen')
        .flush({ emails: [{ ...newsletter, wunsch: 'OFFEN' }], weitere: false });
    });
    http.expectOne('/api/postfaecher/q2/absender').flush([regel]);
    await ruhe();
    expect(status()).toContain('„Neues im Herbst“ wird eingelesen');
    expect(knopf('„Neues im Herbst“ doch einlesen')).toBeUndefined();
  });

  it('lassen einen Absender merken und wieder vergessen', async () => {
    const { http, seite, knopf, ruhe } = await starte();
    knopf('Für neues@example.com festlegen, ob E-Mails eingelesen werden')!.click();
    await ruhe();
    knopf('Immer überspringen')!.click();
    const merken = http.expectOne({ method: 'PUT', url: '/api/postfaecher/q2/absender' });
    expect(merken.request.body).toEqual({ adresse: 'neues@example.com', einlesen: false });

    expect(seite.querySelector('section')?.textContent).toContain('Wird immer eingelesen');
    knopf('Regel für bank@example.com vergessen')!.click();
    http.expectOne({ method: 'DELETE', url: '/api/postfaecher/q2/absender/r1' });
  });

  it('sagen, wenn eine E-Mail nicht mehr im Postfach liegt', async () => {
    const { seite } = await starte([{ ...newsletter, wunsch: 'NICHT_GEFUNDEN' }]);
    expect(seite.textContent).toContain('liegt nicht mehr im Postfach');
  });

  it('sagen, wenn nichts übersprungen ist', async () => {
    const { seite } = await starte([]);
    expect(seite.textContent).toContain('nichts übersprungen');
  });
});
