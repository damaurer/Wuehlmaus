import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { wortlaut } from '../sprache/wortlaut.testhilfe';
import { Sicherung } from './sicherung';

describe('Sicherung', () => {
  const neu = {
    zustand: 'NEU',
    text: wortlaut('Bestätige den Ordner.'),
    ordner: '/mnt/sicherung',
    selberDatentraeger: false,
    befehle: [],
    einrichtbar: true,
    laeuft: false,
    dateien: 0,
  };
  const bereit = { ...neu, zustand: 'BEREIT', text: wortlaut('Erreichbar.'), einrichtbar: false };

  async function starte(stand: object) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Sicherung);
    const seite = ansicht.nativeElement as HTMLElement;
    const lade = async (naechster: object) => {
      await vi.waitFor(() => {
        ansicht.detectChanges();
        http.expectOne({ method: 'GET', url: '/api/sicherung' }).flush(naechster);
      });
      await ansicht.whenStable();
    };
    await lade(stand);
    const knopf = (name: string) =>
      [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === name);
    return { ansicht, seite, http, lade, knopf };
  }

  afterEach(() => vi.useRealTimers());

  it('zeigt ohne Ordner, was am Gerät zu tun ist', async () => {
    const { seite, knopf } = await starte({
      ...neu,
      zustand: 'KEINES',
      ordner: undefined,
      einrichtbar: false,
      zeile: 'WUEHLMAUS_SICHERUNG=/mnt/sicherung/wuehlmaus',
      befehle: ['docker compose up --detach --wait'],
    });
    expect([...seite.querySelectorAll('code')].map((c) => c.textContent)).toEqual([
      'WUEHLMAUS_SICHERUNG=/mnt/sicherung/wuehlmaus',
      'docker compose up --detach --wait',
    ]);
    expect(knopf('Hierhin sichern')).toBeUndefined();
    expect(knopf('Jetzt sichern')).toBeUndefined();
  });

  it('richtet den Ordner nach Bestätigung ein und verfolgt die erste Sicherung', async () => {
    const { ansicht, seite, http, lade, knopf } = await starte(neu);
    const geaendert = vi.fn();
    ansicht.componentInstance.geaendert.subscribe(geaendert);
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true });

    knopf('Hierhin sichern')!.click();
    http.expectOne({ method: 'PUT', url: '/api/sicherung/ziel' }).flush(null);
    await lade({ ...bereit, laeuft: true });
    expect(geaendert).toHaveBeenCalledOnce();
    expect(seite.textContent).toContain('Die Wühlmaus sichert gerade.');
    expect(knopf('Jetzt sichern')!.disabled).toBe(true);

    vi.advanceTimersByTime(5_000);
    await lade({ ...bereit, letzte: '2026-12-24T03:30:00Z', dateien: 12 });
    expect(seite.textContent).toContain('mit 12 Dateien');
    expect(knopf('Jetzt sichern')!.disabled).toBe(false);
  });

  it('nennt den Befehl zum Zurückspielen, sobald es etwas zurückzuspielen gibt', async () => {
    const { seite } = await starte({ ...bereit, letzte: '2026-12-24T03:30:00Z', dateien: 12 });
    expect(seite.querySelector('details code')?.textContent).toBe(
      'docker compose run --rm backend sicherung-zurueckspielen',
    );
  });

  it('sagt nicht zweimal, dass das Ziel fehlt', async () => {
    const text = wortlaut('Der Ordner fehlt.');
    const { seite } = await starte({ ...bereit, zustand: 'NICHT_DA', text, warnung: text });
    expect(seite.textContent?.split('Der Ordner fehlt.')).toHaveLength(2);
  });

  it('zeigt die Warnung und warum das Backend ablehnt', async () => {
    const { ansicht, seite, http, lade, knopf } = await starte({
      ...bereit,
      warnung: wortlaut('Die letzte Sicherung ist gescheitert.'),
    });
    expect(seite.querySelector('.warnung')?.textContent).toContain('gescheitert');

    knopf('Jetzt sichern')!.click();
    http
      .expectOne({ method: 'POST', url: '/api/sicherung' })
      .flush({ text: wortlaut('Gerade nicht.') }, { status: 409, statusText: 'Conflict' });
    await lade(bereit);
    ansicht.detectChanges();
    expect(seite.querySelector('.hinweis')?.textContent).toContain('Gerade nicht.');
  });
});
