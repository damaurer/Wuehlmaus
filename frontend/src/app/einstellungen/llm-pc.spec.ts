import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { LlmPc } from './llm-pc';

describe('LlmPc', () => {
  const angaben = {
    mac: '3c:7c:3f:12:a4:9e',
    hoechstensMinuten: 3,
    abDokumenten: 10,
    taeglichUm: '18:00',
    ruheVon: '22:00',
    ruheBis: '07:00',
    nachlaufMinuten: 15,
  };
  const leer = { moeglich: true, weckerDa: true };
  const versuch = {
    anlass: 'TEST',
    ergebnis: 'LAEUFT',
    beginn: '2026-01-02T10:00:00Z',
    bis: '2026-01-02T10:03:00Z',
    schonWach: false,
  };

  async function starte(stand: object) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(LlmPc);
    ansicht.detectChanges();
    const antworte = async (neu: object) => {
      const anfrage = await vi.waitFor(() => http.expectOne('/api/llm/wecken'));
      anfrage.flush(neu);
      await vi.waitFor(() => ansicht.detectChanges());
      await ansicht.whenStable();
    };
    await antworte(stand);
    const seite = ansicht.nativeElement as HTMLElement;
    return {
      ansicht,
      seite,
      http,
      antworte,
      schritte: () => [...seite.querySelectorAll('.versuch li')].map((e) => e.textContent),
      klicke: async (name: string) => {
        [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === name)!.click();
        await ansicht.whenStable();
      },
    };
  }

  afterEach(() => vi.useRealTimers());

  it('braucht zuerst ein LLM im Heimnetz', async () => {
    const { seite } = await starte({ moeglich: false, weckerDa: false });
    expect(seite.textContent).toContain('Stelle zuerst oben ein LLM ein');
    expect(seite.querySelector('button')).toBeNull();
  });

  it('schlägt gebündeltes Wecken mit Ruhezeit vor', async () => {
    const { seite, http, klicke } = await starte(leer);
    expect(seite.textContent).toContain('Die Wühlmaus schaltet keinen PC ein.');
    await klicke('Wecken einrichten');
    seite.querySelector<HTMLInputElement>('input[name=mac]')!.value = angaben.mac;
    await klicke('Speichern');
    expect(http.expectOne({ method: 'PUT', url: '/api/llm/wecken' }).request.body).toEqual(angaben);
  });

  it('weckt auf Wunsch nur für Fragen', async () => {
    const { seite, http, klicke } = await starte({ ...leer, angaben });
    expect(seite.textContent).toContain('Weckt 3C:7C:3F:12:A4:9E');
    expect(seite.textContent).toContain('ab 10 Stück, sonst einmal am Tag um 18:00 Uhr');
    expect(seite.textContent).toContain('Von 22:00 bis 07:00 Uhr wecken ihn nur Fragen');
    await klicke('Wecken ändern');
    seite.querySelector<HTMLInputElement>('input[type=checkbox]')!.click();
    await klicke('Speichern');
    expect(http.expectOne({ method: 'PUT', url: '/api/llm/wecken' }).request.body).toEqual({
      mac: angaben.mac,
      hoechstensMinuten: 3,
      nachlaufMinuten: 15,
    });
  });

  it('gibt das Programm für den PC mit Adresse und Schlüssel aus', async () => {
    const { seite, http, klicke, antworte } = await starte({ ...leer, angaben });
    expect(seite.textContent).toContain('danach noch 15 Minuten');
    const blob = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:probe');
    const klick = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockReturnValue();
    // Unter localhost hülfe die Datei nicht, dort laufen aber die Tests.
    seite.querySelectorAll<HTMLButtonElement>('.programm button').forEach((k) => {
      expect(k.disabled).toBe(true);
      k.disabled = false;
    });
    await klicke('Programm für Windows');
    http
      .expectOne('/llm-pc/wuehlmaus-wachhalten.ps1')
      .flush("$Adresse = '{{ADRESSE}}'; $Schluessel = '{{SCHLUESSEL}}'");
    const schluessel = await vi.waitFor(() => http.expectOne('/api/llm/wecken/programm'));
    schluessel.flush({ schluessel: 'abc123' });
    await antworte({ ...leer, angaben, programm: {} });
    expect(await (blob.mock.calls[0][0] as Blob).text()).toContain(
      `$Adresse = '${location.origin}'; $Schluessel = 'abc123'`,
    );
    expect(klick).toHaveBeenCalledOnce();
    expect(seite.querySelector('code')?.textContent).toContain('-Einrichten');
    expect(seite.textContent).toContain('Das Programm hat sich noch nicht gemeldet.');
    vi.restoreAllMocks();
  });

  it('zeigt beim Test Schritt für Schritt, wie weit der PC ist', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true });
    const { seite, http, klicke, antworte, schritte } = await starte({ ...leer, angaben });
    await klicke('Jetzt testen');
    http.expectOne({ method: 'POST', url: '/api/llm/wecken/test' }).flush(null);
    await antworte({ ...leer, angaben, letzter: versuch });
    expect(schritte()).toEqual(['Wecksignal gesendet', 'Wartet, bis der PC antwortet …']);

    await vi.advanceTimersByTimeAsync(2_000);
    const wach = { ...versuch, wachAm: '2026-01-02T10:00:41Z' };
    await antworte({ ...leer, angaben, letzter: wach });
    expect(schritte()).toEqual([
      'Wecksignal gesendet',
      'PC antwortet nach 41 Sekunden',
      'Wartet, bis das LLM bereit ist …',
    ]);

    await vi.advanceTimersByTimeAsync(2_000);
    const fertig = { ...wach, ergebnis: 'BEREIT', endeAm: '2026-01-02T10:01:12Z' };
    await antworte({ ...leer, angaben, letzter: fertig });
    expect(schritte().at(-1)).toBe('LLM bereit nach 72 Sekunden');
    expect(seite.querySelector('.versuch .warnung')).toBeNull();
    await vi.advanceTimersByTimeAsync(5_000);
    http.expectNone('/api/llm/wecken');
  });

  it.each([
    ['KEINE_ANTWORT', 'Prüfe die MAC-Adresse'],
    ['OHNE_LLM', 'Der PC ist wach, aber das LLM antwortet nicht.'],
    ['OHNE_WECKER', 'der Container „Wecker“ läuft nicht'],
    ['OHNE_NETZ', 'sieht dein Heimnetz nicht'],
  ])('sagt bei %s, was zu prüfen ist', async (ergebnis, satz) => {
    const { seite } = await starte({
      ...leer,
      angaben,
      letzter: { ...versuch, ergebnis, endeAm: versuch.bis },
    });
    expect(seite.querySelector('.versuch .warnung')?.textContent).toContain(satz);
  });

  it('merkt an, dass ein wacher PC nichts beweist', async () => {
    const { seite, schritte } = await starte({
      ...leer,
      angaben,
      letzter: { ...versuch, ergebnis: 'BEREIT', schonWach: true, endeAm: versuch.beginn },
    });
    expect(schritte()[0]).toBe('Der PC war schon wach.');
    expect(seite.querySelector('.versuch .warnung')?.textContent).toContain('teste noch einmal');
  });
});
