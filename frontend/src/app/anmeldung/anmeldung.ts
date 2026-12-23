import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom, tap } from 'rxjs';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';

type Stand = components['schemas']['Anmeldestand'];

/** Weiß, wer an diesem Gerät angemeldet ist. Die Sitzung selbst steckt in einem Cookie, das nur der Server liest. */
@Injectable({ providedIn: 'root' })
export class Anmeldung {
  private readonly http = inject(HttpClient);
  private readonly aenderung = inject(Aenderung);

  private readonly stand = signal<Stand | undefined>(undefined);
  private readonly gestoertIntern = signal(false);
  /** Das Backend hat geantwortet, aber nicht mit dem Stand. */
  readonly gestoert = this.gestoertIntern.asReadonly();

  readonly person = computed(() => this.stand()?.person);

  /** Was die Anwendung gerade zeigt. */
  readonly schritt = computed(() => {
    const stand = this.stand();
    if (!stand) {
      return 'laden';
    }
    if (!stand.eingerichtet) {
      return 'einrichten';
    }
    if (!stand.person) {
      return 'anmelden';
    }
    return stand.person.passwortVorlaeufig ? 'passwort' : 'fertig';
  });

  async lade() {
    this.gestoertIntern.set(false);
    try {
      this.stand.set(await firstValueFrom(this.http.get<Stand>('/api/anmeldung')));
    } catch (fehler) {
      // Ohne Verbindung meldet sich das Heimnetz, dann steht der Hinweis schon da.
      this.gestoertIntern.set(!(fehler instanceof HttpErrorResponse && fehler.status === 0));
    }
  }

  async richteEin(name: string, anmeldename: string, passwort: string) {
    await this.aenderung.sende('post', '/api/anmeldung/ersteinrichtung', {
      inhalt: { name, anmeldename, passwort },
    });
    await this.lade();
  }

  async meldeAn(anmeldename: string, passwort: string) {
    await this.aenderung.sende('post', '/api/anmeldung', { inhalt: { anmeldename, passwort } });
    await this.lade();
  }

  async meldeAb() {
    await this.aenderung.sende('delete', '/api/anmeldung', {});
    this.beendet();
  }

  async aenderePasswort(bisher: string, neu: string) {
    await this.aenderung.sende('put', '/api/ich/passwort', { inhalt: { bisher, neu } });
    await this.lade();
  }

  /** Die Sitzung gilt nicht mehr. Damit verschwindet auch alles, was noch auf dem Bildschirm stand. */
  beendet() {
    this.stand.update((stand) => stand && { eingerichtet: true });
  }
}

/** Zeigt die Anmeldung, sobald das Backend die Sitzung nicht mehr kennt. */
export const sitzungBeobachten: HttpInterceptorFn = (anfrage, weiter) => {
  const anmeldung = inject(Anmeldung);
  return weiter(anfrage).pipe(
    tap({
      error: (fehler: unknown) => {
        if (fehler instanceof HttpErrorResponse && fehler.status === 401) {
          anmeldung.beendet();
        }
      },
    }),
  );
};
