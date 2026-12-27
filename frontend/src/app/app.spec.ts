import { readFileSync } from 'node:fs';
import { HttpResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, TitleStrategy, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { SwUpdate } from '@angular/service-worker';
import { Subject, of } from 'rxjs';
import { PROBESPRACHEN } from '../sprachen/probesprachen';
import { DEUTSCH } from '../sprachen/sprachen';
import { sitzungBeobachten } from './anmeldung/anmeldung';
import { App } from './app';
import { routes } from './app.routes';
import { OffeneVorschlaege } from './eingang/offene-vorschlaege';
import { heimnetzBeobachten } from './rahmen/heimnetz';
import { Seitentitel } from './rahmen/seitentitel';
import { Texte } from './sprache/texte';

describe('App', () => {
  const offeneVorschlaege = signal(0);
  /** Was die App beim Öffnen meldet. Offene Anfragen danach hielten sonst jeden Test auf. */
  let neuigkeiten: object[] = [];
  const versionen = new Subject<{ type: string }>();

  const erika = {
    id: '1',
    name: 'Erika',
    anmeldename: 'erika',
    rolle: 'VERWALTER',
    passwortVorlaeufig: false,
  };

  async function starte(stand: object = { eingerichtet: true, person: erika }, status = 200) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(
          withInterceptors([
            (anfrage, weiter) =>
              anfrage.url === '/api/neuigkeiten'
                ? of(new HttpResponse({ body: neuigkeiten }))
                : weiter(anfrage),
            heimnetzBeobachten,
            sitzungBeobachten,
          ]),
        ),
        provideHttpClientTesting(),
        provideRouter(routes),
        { provide: TitleStrategy, useClass: Seitentitel },
        { provide: OffeneVorschlaege, useValue: { anzahl: offeneVorschlaege } },
        {
          provide: SwUpdate,
          useValue: { versionUpdates: versionen, unrecoverable: new Subject() },
        },
      ],
    });
    const ansicht = TestBed.createComponent(App);
    document.body.append(ansicht.nativeElement);
    ansicht.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/anmeldung').flush(stand, { status, statusText: String(status) });
    await new Promise((weiter) => setTimeout(weiter));
    await ansicht.whenStable();
    return { ansicht, seite: ansicht.nativeElement as HTMLElement, http };
  }

  function fuelleAus(seite: HTMLElement, werte: Record<string, string>) {
    for (const [feld, wert] of Object.entries(werte)) {
      seite.querySelector<HTMLInputElement>(`input[name=${feld}]`)!.value = wert;
    }
    seite.querySelector<HTMLButtonElement>('button[type=submit]')?.click();
  }

  function knopf(seite: HTMLElement, text: string) {
    return [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === text);
  }

  it('zeigt im Menü nur Bereiche mit Inhalt', async () => {
    const { ansicht, seite } = await starte();
    const namen = (form: string) =>
      [...seite.querySelectorAll(`app-navigation.${form} a`)].map((a) => a.textContent?.trim());

    expect(namen('liste')).toEqual([
      'Assistent',
      'Dokumente',
      'Eingang',
      'Überblick',
      'Ablageorte',
      'Quellen',
      'Einstellungen',
    ]);
    expect(namen('leiste')).toEqual(['Assistent', 'Dokumente', 'Eingang', 'Überblick']);

    const eingang = () => seite.querySelector('app-navigation.leiste a[href="/eingang"]')!;
    expect(eingang().getAttribute('aria-label')).toBeNull();
    offeneVorschlaege.set(120);
    await ansicht.whenStable();
    expect(eingang().querySelector('.zaehler')?.textContent).toBe('99+');
    expect(eingang().getAttribute('aria-label')).toBe('Eingang, 120 offene Vorschläge');
    offeneVorschlaege.set(0);
  });

  it('zeigt ohne Anmeldung weder Menü noch Ansicht', async () => {
    const { ansicht, seite, http } = await starte({ eingerichtet: true });
    expect(seite.querySelector('h1')?.textContent).toBe('Anmelden');
    expect(seite.querySelector('nav, router-outlet')).toBeNull();

    fuelleAus(seite, { anmeldename: 'erika', passwort: 'falsch' });
    const versuch = http.expectOne({ method: 'POST', url: '/api/anmeldung' });
    expect(versuch.request.body).toEqual({ anmeldename: 'erika', passwort: 'falsch' });
    versuch.flush(
      { text: { schluessel: 'konto.fehler.anmeldungFalsch', werte: {} } },
      { status: 400, statusText: 'Bad Request' },
    );
    await ansicht.whenStable();
    expect(seite.querySelector('[role=alert]')?.textContent?.trim()).toBe(
      'Anmeldename oder Passwort stimmt nicht.',
    );

    fuelleAus(seite, { passwort: 'richtig' });
    http.expectOne({ method: 'POST', url: '/api/anmeldung' }).flush(null);
    await vi.waitFor(() =>
      http
        .expectOne({ method: 'GET', url: '/api/anmeldung' })
        .flush({ eingerichtet: true, person: erika }),
    );
    await vi.waitFor(async () => {
      await ansicht.whenStable();
      expect(seite.querySelector('nav')).not.toBeNull();
    });
  });

  it('merkt sich die Sprache von vor der Anmeldung im Konto', async () => {
    const { ansicht, seite, http } = await starte({ eingerichtet: true });
    const texte = TestBed.inject(Texte);
    texte.angebot.set([DEUTSCH, ...PROBESPRACHEN]);
    await ansicht.whenStable();
    const wahl = seite.querySelector('select')!;
    expect([...wahl.options].map((o) => o.lang)).toEqual(['de', 'en-XA', 'ar-XB']);
    expect(seite.querySelector('app-ki-hinweis')?.textContent).toBe('');

    wahl.value = 'ar-XB';
    wahl.dispatchEvent(new Event('change'));
    await vi.waitFor(async () => {
      await ansicht.whenStable();
      expect(document.documentElement.dir).toBe('rtl');
    });
    expect(seite.querySelector('app-ki-hinweis')?.textContent).toBe(texte.t('sprache.kiHinweis'));

    fuelleAus(seite, { anmeldename: 'erika', passwort: 'richtig' });
    http.expectOne({ method: 'POST', url: '/api/anmeldung' }).flush(null);
    await vi.waitFor(() =>
      http
        .expectOne({ method: 'GET', url: '/api/anmeldung' })
        .flush({ eingerichtet: true, person: erika }),
    );
    const anfrage = await vi.waitFor(() => http.expectOne('/api/ich/sprache'));
    expect(anfrage.request.body).toEqual({ sprache: 'ar-XB' });
    anfrage.flush(null);
    await vi.waitFor(async () => {
      await ansicht.whenStable();
      expect(seite.querySelector('nav')).not.toBeNull();
    });
    expect(texte.sprache().code).toBe('ar-XB');
    await texte.wechsle('de');
  });

  it('nimmt die Sprache des Kontos', async () => {
    vi.spyOn(navigator, 'languages', 'get').mockReturnValue(['ar-XB']);
    await starte({ eingerichtet: true, person: { ...erika, sprache: 'en-XA' } });
    vi.restoreAllMocks();
    await vi.waitFor(() => expect(document.documentElement.lang).toBe('en-XA'));
    await TestBed.inject(Texte).wechsle('de');
  });

  it('legt beim ersten Start das erste Konto an', async () => {
    const { seite, http } = await starte({ eingerichtet: false });
    expect(seite.querySelector('h1')?.textContent).toBe('Erstes Konto anlegen');

    // Derselbe Aufruf, mit dem die Prüfung im fertigen Image ihren Code holt.
    const befehl = seite.querySelector('code')!.textContent!.trim();
    const pruefung = readFileSync('../deploy/pruefung/betrieb.sh', 'utf8');
    expect(pruefung).toContain(befehl.replace('docker compose exec', 'compose exec -T'));

    fuelleAus(seite, {
      code: 'abcd-efgh-jkmn-pqrs',
      name: 'Erika',
      anmeldename: 'erika',
      passwort: 'ganz langes Passwort',
    });
    expect(http.expectOne('/api/anmeldung/ersteinrichtung').request.body).toEqual({
      code: 'abcd-efgh-jkmn-pqrs',
      name: 'Erika',
      anmeldename: 'erika',
      passwort: 'ganz langes Passwort',
    });
  });

  it('sagt nach dem Zurücksetzen, wer es war, und verlangt ein eigenes Passwort', async () => {
    const { seite } = await starte({
      eingerichtet: true,
      person: {
        ...erika,
        passwortVorlaeufig: true,
        passwortZurueckgesetzt: { am: '2026-01-02T10:00:00Z', von: 'Max' },
      },
    });
    expect(seite.querySelector('h1')?.textContent).toBe('Eigenes Passwort festlegen');
    expect(seite.textContent).toContain('Max hat dein Passwort am 2. Januar 2026');
    expect(seite.querySelector('nav')).toBeNull();
  });

  it('sagt nach dem Zurücksetzen am Gerät, dass es dort war', async () => {
    const { seite } = await starte({
      eingerichtet: true,
      person: {
        ...erika,
        passwortVorlaeufig: true,
        passwortZurueckgesetzt: { am: '2026-01-02T10:00:00Z' },
      },
    });
    expect(seite.querySelector('.hinweis')?.textContent).toMatch(
      /^Dein Passwort wurde am 2\. Januar 2026.* auf dem Gerät zurückgesetzt/,
    );
  });

  it('nennt dem Verwalter den Befehl, der ihn wieder hineinlässt', async () => {
    const { seite } = await starte({ eingerichtet: true });
    const hilfe = seite.querySelector('details')!;
    expect(hilfe.open).toBe(false);
    expect(hilfe.querySelector('summary')?.textContent).toBe('Passwort vergessen?');
    const befehl = hilfe.querySelector('code')!.textContent!.trim();
    // Derselbe Aufruf, mit dem die Prüfung im fertigen Image wieder hineinkommt.
    const pruefung = readFileSync('../deploy/pruefung/betrieb.sh', 'utf8');
    expect(pruefung).toContain(befehl.replace('docker compose exec', 'compose exec -T'));
  });

  it('zeigt wieder die Anmeldung, sobald die Sitzung beendet ist', async () => {
    const { ansicht, seite, http } = await starte();
    http.expectOne('/api/zustand').flush({}, { status: 401, statusText: 'Unauthorized' });
    await ansicht.whenStable();
    expect(seite.querySelector('h1')?.textContent).toBe('Anmelden');
    expect(seite.querySelector('nav')).toBeNull();
  });

  it('wartet, solange das Backend noch startet', async () => {
    const { seite, http } = await starte({}, 502);
    expect(seite.querySelector('h1')?.textContent).toBe('Die Wühlmaus ist noch nicht bereit');
    knopf(seite, 'Erneut versuchen')?.click();
    http.expectOne('/api/anmeldung');
  });

  it('sagt ohne Heimnetz Bescheid, bis die Verbindung zurück ist', async () => {
    const { ansicht, seite, http } = await starte();
    http.expectOne('/api/zustand').error(new ProgressEvent('error'));
    await ansicht.whenStable();
    expect(seite.textContent).toContain('Keine Verbindung zur Wühlmaus.');

    knopf(seite, 'Erneut versuchen')?.click();
    http.expectOne('/api/zustand').flush({ bereit: true, hinweise: [] });
    await ansicht.whenStable();
    expect(seite.textContent).not.toContain('Keine Verbindung zur Wühlmaus.');
  });

  it('hält eine Fehlerantwort nicht für ein fehlendes Heimnetz', async () => {
    const { ansicht, seite, http } = await starte();
    const anfrage = http.expectOne('/api/zustand');
    expect(anfrage.request.headers.has('ngsw-bypass')).toBe(true);
    anfrage.flush('', { status: 502, statusText: 'Bad Gateway' });
    await ansicht.whenStable();
    expect(seite.textContent).not.toContain('Keine Verbindung zur Wühlmaus.');
  });

  describe('Neuigkeiten', () => {
    afterEach(() => (neuigkeiten = []));

    const dokumente = {
      art: 'neue_dokumente',
      text: { schluessel: 'neuigkeit.dokumente', werte: { anzahl: 5, unsicher: 1 } },
      adresse: '/dokumente?neuSeit=2026-01-02T10:00:00Z',
      bis: '2026-01-03T10:00:00Z',
    };
    const frist = {
      art: 'vorschlagsfrist',
      text: { schluessel: 'neuigkeit.vorschlagsfrist', werte: { anzahl: 1, tage: 2 } },
      adresse: '/eingang',
      bis: '2026-01-03T10:00:00Z',
    };
    const zeilen = (seite: HTMLElement) =>
      [...seite.querySelectorAll('app-neuigkeiten a')].map((a) => a.textContent?.trim());

    it('stehen beim Öffnen da und führen zur Liste, jede nur einmal', async () => {
      neuigkeiten = [dokumente, frist];
      const { ansicht, seite, http } = await starte();
      expect(zeilen(seite)).toEqual([
        '5 neue Dokumente seit deinem letzten Besuch, 1 davon unsicher.',
        'Ein Vorschlag gilt in höchstens 2 Tagen als angenommen.',
      ]);

      const verweis = seite.querySelector<HTMLAnchorElement>('app-neuigkeiten a')!;
      expect(verweis.getAttribute('href')).toBe(dokumente.adresse);
      verweis.click();
      const anfrage = http.expectOne('/api/neuigkeiten/gesehen');
      expect(anfrage.request.body).toEqual([{ art: dokumente.art, bis: dokumente.bis }]);
      await vi.waitFor(() => expect(zeilen(seite)).toHaveLength(1));
      await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe(dokumente.adresse));

      // Kommt die Person zurück, bevor das Backend es weiß, bleibt die Zeile trotzdem weg.
      document.dispatchEvent(new Event('visibilitychange'));
      await new Promise((weiter) => setTimeout(weiter));
      ansicht.detectChanges();
      expect(zeilen(seite)).toHaveLength(1);
      anfrage.flush(null);
    });

    it('lassen sich schließen und kommen erst mit etwas Neuem wieder', async () => {
      neuigkeiten = [dokumente];
      const { seite, http } = await starte();
      seite.querySelector<HTMLButtonElement>('app-neuigkeiten button')!.click();
      http.expectOne('/api/neuigkeiten/gesehen').flush(null);
      await vi.waitFor(() => expect(zeilen(seite)).toEqual([]));

      const weitere = {
        ...dokumente,
        text: { schluessel: 'neuigkeit.dokumente', werte: { anzahl: 1, unsicher: 0 } },
        bis: '2026-01-04T10:00:00Z',
      };
      neuigkeiten = [weitere];
      document.dispatchEvent(new Event('visibilitychange'));
      await vi.waitFor(() =>
        expect(zeilen(seite)).toEqual(['1 neues Dokument seit deinem letzten Besuch.']),
      );
    });
  });

  it('bietet eine neue Version an', async () => {
    const { ansicht, seite } = await starte();
    expect(knopf(seite, 'Neu laden')).toBeUndefined();
    versionen.next({ type: 'VERSION_READY' });
    await ansicht.whenStable();
    expect(knopf(seite, 'Neu laden')).toBeDefined();
  });

  it('gibt jeder Ansicht einen Titel und fängt unbekannte Adressen ab', async () => {
    await starte();
    const harness = await RouterTestingHarness.create('/');
    expect(document.title).toBe('Assistent – Wühlmaus');

    await harness.navigateByUrl('/gibt-es-nicht');
    expect(document.title).toBe('Seite nicht gefunden – Wühlmaus');
  });
});
