import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { TitleStrategy, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { SwUpdate } from '@angular/service-worker';
import { Subject } from 'rxjs';
import { App } from './app';
import { routes } from './app.routes';
import { heimnetzBeobachten } from './rahmen/heimnetz';
import { Seitentitel } from './rahmen/seitentitel';

describe('App', () => {
  const versionen = new Subject<{ type: string }>();

  async function starte() {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([heimnetzBeobachten])),
        provideHttpClientTesting(),
        provideRouter(routes),
        { provide: TitleStrategy, useClass: Seitentitel },
        {
          provide: SwUpdate,
          useValue: { versionUpdates: versionen, unrecoverable: new Subject() },
        },
      ],
    });
    const ansicht = TestBed.createComponent(App);
    document.body.append(ansicht.nativeElement);
    await ansicht.whenStable();
    return {
      ansicht,
      seite: ansicht.nativeElement as HTMLElement,
      http: TestBed.inject(HttpTestingController),
    };
  }

  function knopf(seite: HTMLElement, text: string) {
    return [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === text);
  }

  it('zeigt im Menü nur Bereiche mit Inhalt', async () => {
    const { seite } = await starte();
    const namen = (form: string) =>
      [...seite.querySelectorAll(`app-navigation.${form} a`)].map((a) => a.textContent?.trim());

    expect(namen('liste')).toEqual(['Assistent', 'Einstellungen']);
    expect(namen('leiste')).toEqual(['Assistent']);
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
