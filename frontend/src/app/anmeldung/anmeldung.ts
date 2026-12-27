import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { DOCUMENT, Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom, tap } from 'rxjs';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';
import { Texte } from '../sprache/texte';

type Stand = components['schemas']['Anmeldestand'];

/** Weiß, wer an diesem Gerät angemeldet ist. Die Sitzung selbst steckt in einem Cookie, das nur der Server liest. */
@Injectable({ providedIn: 'root' })
export class Anmeldung {
  private readonly http = inject(HttpClient);
  private readonly aenderung = inject(Aenderung);
  private readonly texte = inject(Texte);
  private readonly fenster = inject(DOCUMENT).defaultView;

  /** Vor der Anmeldung gewählt. Hat das Konto noch keine eigene Sprache, bekommt es diese. */
  private vorabGewaehlt?: string;

  private auffrischung?: Promise<Stand>;

  private readonly stand = signal<Stand | undefined>(undefined);
  private readonly gestoertIntern = signal(false);
  /** Das Backend hat geantwortet, aber nicht mit dem Stand. */
  readonly gestoert = this.gestoertIntern.asReadonly();

  readonly person = computed(() => this.stand()?.person);

  /** Der fremde Anmeldedienst, etwa Keycloak. Meistens gibt es keinen. */
  readonly anbieter = computed(() => this.stand()?.anbieter);

  /** Hat die Person die Einrichtung geöffnet oder verlassen, gilt das bis zum Neuladen. */
  private readonly einrichtungOffen = signal<boolean | undefined>(undefined);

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
    if (stand.person.passwortVorlaeufig) {
      return 'passwort';
    }
    return (this.einrichtungOffen() ?? stand.einrichtungLaeuft) ? 'einrichtung' : 'fertig';
  });

  async lade() {
    this.gestoertIntern.set(false);
    try {
      const stand = await firstValueFrom(this.http.get<Stand>('/api/anmeldung'));
      // Erst danach erscheint etwas, sonst wäre es kurz in der falschen Sprache zu sehen.
      await this.texte.wechsle(await this.spracheZu(stand));
      this.stand.set(stand);
    } catch (fehler) {
      // Ohne Verbindung meldet sich das Heimnetz, dann steht der Hinweis schon da.
      this.gestoertIntern.set(!(fehler instanceof HttpErrorResponse && fehler.status === 0));
    }
  }

  /** Ein anderer Verwalter kann die Rolle geändert haben, während die App offen ist. */
  async frischeAuf() {
    const bisher = this.person();
    if (!bisher) {
      return;
    }
    this.auffrischung ??= firstValueFrom(this.http.get<Stand>('/api/anmeldung'));
    try {
      const { person } = await this.auffrischung;
      const { rolle, passwortVorlaeufig } = person ?? bisher;
      this.stand.update((stand) =>
        stand?.person?.id === person?.id &&
        stand?.person &&
        (stand.person.rolle !== rolle || stand.person.passwortVorlaeufig !== passwortVorlaeufig)
          ? { ...stand, person: { ...stand.person, rolle, passwortVorlaeufig } }
          : stand,
      );
    } catch {
      // Dann bleibt es beim bisherigen Stand, das Backend prüft die Rolle ohnehin selbst.
    } finally {
      this.auffrischung = undefined;
    }
  }

  /** Die des Kontos geht vor. */
  private async spracheZu({ person }: Stand) {
    if (!person) {
      return this.vorabGewaehlt;
    }
    const vorab = this.vorabGewaehlt;
    this.vorabGewaehlt = undefined;
    if (!person.sprache && vorab) {
      person.sprache = vorab;
      await this.speichereSprache(vorab).catch((fehler) => console.error(fehler));
    }
    return person.sprache;
  }

  /** Gilt für das Konto auf allen Geräten, vor der Anmeldung nur hier und bis zum Neuladen. */
  async waehleSprache(sprache: string) {
    if (this.person()) {
      await this.speichereSprache(sprache);
      this.stand.update(
        (stand) => stand?.person && { ...stand, person: { ...stand.person, sprache } },
      );
    } else {
      this.vorabGewaehlt = sprache;
    }
    await this.texte.wechsle(sprache);
  }

  private speichereSprache(sprache: string) {
    return this.aenderung.sende('put', '/api/ich/sprache', { inhalt: { sprache } });
  }

  async richteEin(code: string, name: string, anmeldename: string, passwort: string) {
    await this.aenderung.sende('post', '/api/anmeldung/ersteinrichtung', {
      inhalt: { code, name, anmeldename, passwort },
    });
    await this.lade();
  }

  oeffneEinrichtung() {
    this.einrichtungOffen.set(true);
  }

  verlasseEinrichtung() {
    this.einrichtungOffen.set(false);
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

  /** Danach geht der Browser zum Anmeldedienst und kommt mit einem `Anbieterergebnis` zurück. */
  async verknuepfe(passwort: string) {
    const { adresse } = await this.aenderung.sende('post', '/api/ich/anbieter', {
      inhalt: { passwort },
    });
    this.fenster?.location.assign(adresse);
  }

  async trenne() {
    await this.aenderung.sende('delete', '/api/ich/anbieter', {});
    await this.lade();
  }

  /** Die Sitzung gilt nicht mehr. Damit verschwindet auch alles, was noch auf dem Bildschirm stand. */
  beendet() {
    this.einrichtungOffen.set(undefined);
    this.stand.update(
      (stand) =>
        stand && {
          eingerichtet: true,
          einrichtungLaeuft: false,
          anbieter: stand.anbieter && { name: stand.anbieter.name },
        },
    );
    void this.texte.wechsle();
  }
}

/** Zeigt die Anmeldung, sobald das Backend die Sitzung nicht mehr kennt, und nur noch, was die Rolle erlaubt. */
export const sitzungBeobachten: HttpInterceptorFn = (anfrage, weiter) => {
  const anmeldung = inject(Anmeldung);
  return weiter(anfrage).pipe(
    tap({
      error: (fehler: unknown) => {
        if (fehler instanceof HttpErrorResponse && fehler.status === 401) {
          anmeldung.beendet();
        } else if (fehler instanceof HttpErrorResponse && fehler.status === 403) {
          void anmeldung.frischeAuf();
        }
      },
    }),
  );
};
