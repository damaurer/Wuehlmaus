import {
  HttpClient,
  HttpErrorResponse,
  HttpInterceptorFn,
  HttpResponse,
} from '@angular/common/http';
import { DOCUMENT, Injectable, inject, signal } from '@angular/core';
import { tap } from 'rxjs';

const PRUEFABSTAND = 15_000;
const WARTEZEIT = 5_000;

/** Weiß, ob das Gerät die Wühlmaus gerade erreicht. */
@Injectable({ providedIn: 'root' })
export class Heimnetz {
  private readonly http = inject(HttpClient);
  private readonly dokument = inject(DOCUMENT);
  private wiederholung?: ReturnType<typeof setTimeout>;

  private readonly erreichbarIntern = signal(true);
  readonly erreichbar = this.erreichbarIntern.asReadonly();

  private readonly rueckkehrenIntern = signal(0);
  /** Zählt, wie oft die Verbindung zurückkam. Wer das liest, lädt danach neu. */
  readonly rueckkehren = this.rueckkehrenIntern.asReadonly();

  /** Prüft beim Start, beim Zurückkehren in die App und bei jedem Netzwechsel. */
  beobachte() {
    const fenster = this.dokument.defaultView;
    fenster?.addEventListener('online', () => this.pruefe());
    fenster?.addEventListener('offline', () => this.pruefe());
    this.dokument.addEventListener('visibilitychange', () => {
      if (!this.dokument.hidden) {
        this.pruefe();
      }
    });
    this.pruefe();
  }

  /** Das Ergebnis meldet `heimnetzBeobachten`, wie bei jedem anderen Aufruf. */
  pruefe() {
    this.http.get('/api/zustand', { timeout: WARTEZEIT }).subscribe({ error: () => undefined });
  }

  melde(erreichbar: boolean) {
    clearTimeout(this.wiederholung);
    if (!erreichbar) {
      this.wiederholung = setTimeout(() => {
        // Im Hintergrund ruht die Prüfung, "visibilitychange" nimmt sie wieder auf.
        if (!this.dokument.hidden) {
          this.pruefe();
        }
      }, PRUEFABSTAND);
    } else if (!this.erreichbarIntern()) {
      this.rueckkehrenIntern.update((anzahl) => anzahl + 1);
    }
    this.erreichbarIntern.set(erreichbar);
  }
}

/** Liest an jedem API-Aufruf ab, ob die Wühlmaus antwortet. Auch eine Fehlerantwort ist eine Antwort. */
export const heimnetzBeobachten: HttpInterceptorFn = (anfrage, weiter) => {
  if (!anfrage.url.startsWith('/api/')) {
    return weiter(anfrage);
  }
  const heimnetz = inject(Heimnetz);
  // Am Service Worker vorbei: Er würde einen Ausfall als Antwort 504 ausgeben.
  return weiter(anfrage.clone({ setHeaders: { 'ngsw-bypass': 'true' } })).pipe(
    tap({
      next: (ereignis) => {
        if (ereignis instanceof HttpResponse) {
          heimnetz.melde(true);
        }
      },
      error: (fehler: unknown) =>
        heimnetz.melde(fehler instanceof HttpErrorResponse && fehler.status !== 0),
    }),
  );
};
