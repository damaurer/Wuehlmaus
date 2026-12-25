import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { DOCUMENT, Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { Subject, firstValueFrom, takeUntil } from 'rxjs';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { type Angabe, angabe } from '../sprache/texte';
import type { Fund } from './dateisammler';

type Stand = components['schemas']['Hochladestand'];
type Problem = components['schemas']['Hochladeproblem'];
type Fortschritt = components['schemas']['Hochladefortschritt'];

/** So viele Dateien sind zugleich unterwegs. Mehr macht es im Heimnetz nicht schneller. */
const GLEICHZEITIG = 3;
/** Nach einem Abriss wartet der nächste Versuch jedes Mal länger, höchstens so lange. */
const WARTEN_HOECHSTENS = 15_000;
const TAKT = 2_000;
/** So lange darf ein Stück unterwegs sein, danach gilt die Verbindung als abgerissen. */
const STUECK_HOECHSTENS = 180_000;
/** So oft beginnt eine Datei von vorn, wenn das Backend sie nicht mehr kennt. */
const ANFAENGE_HOECHSTENS = 3;

interface Posten {
  readonly pfad: string;
  readonly kennung: string;
  readonly datei: File;
}

/** Alles, was eine Person ausgewählt hat, bis zum Ergebnis. Was währenddessen dazukommt, gehört noch dazu. */
class Stapel {
  readonly id = neueId();
  readonly warteschlange: Posten[] = [];
  readonly kennungen = new Set<string>();
  readonly abbruch = new Subject<void>();
  unterwegs = 0;
  abgebrochen = false;
}

/**
 * Überträgt Dateien Stück für Stück. Das geht weiter, während die Person etwas anderes ansieht, und nach einem
 * Abriss der Verbindung dort, wo es aufgehört hat. Endet die Sitzung, ist auch das Hochladen zu Ende: Es darf nicht
 * unter einem anderen Konto weitergehen.
 */
@Injectable({ providedIn: 'root' })
export class Hochladen {
  private readonly http = inject(HttpClient);
  private readonly aenderung = inject(Aenderung);
  private readonly anmeldung = inject(Anmeldung);
  private readonly fenster = inject(DOCUMENT).defaultView!;

  private stapel?: Stapel;

  private readonly phaseIntern = signal<
    'ruht' | 'liest' | 'uebertraegt' | 'verarbeitet' | 'fertig'
  >('ruht');
  readonly phase = this.phaseIntern.asReadonly();
  /** Wie viele Dateien es sind und wie viele davon erledigt, dazu dasselbe in Byte. */
  readonly gesamt = signal(0);
  readonly erledigt = signal(0);
  readonly bytes = signal(0);
  readonly bytesDa = signal(0);
  /** Gerade antwortet niemand. */
  readonly unterbrochen = signal(false);
  readonly abgebrochen = signal(false);
  /** Was das Backend daraus gemacht hat. */
  readonly stand = signal<Stand | undefined>(undefined);
  /** Was gar nicht erst ankam. */
  private readonly eigeneProbleme = signal<readonly Problem[]>([]);

  readonly probleme = computed(() => [...this.eigeneProbleme(), ...(this.stand()?.probleme ?? [])]);
  readonly anzahlProbleme = computed(
    () => this.eigeneProbleme().length + (this.stand()?.anzahlProbleme ?? 0),
  );

  private readonly warne = (ereignis: Event) => ereignis.preventDefault();

  constructor() {
    const person = computed(() => this.anmeldung.person()?.id);
    effect(() => {
      person();
      untracked(() => this.vergiss());
    });
    effect(() => {
      if (this.phase() === 'uebertraegt') {
        this.fenster.addEventListener('beforeunload', this.warne);
      } else {
        this.fenster.removeEventListener('beforeunload', this.warne);
      }
    });
  }

  /** Ganze Ordner zu durchsuchen, dauert einen Moment. */
  async nimm(suche: Fund[] | Promise<Fund[]>) {
    const person = this.anmeldung.person()?.id;
    if (this.phase() === 'fertig' || this.phase() === 'ruht' || this.abgebrochen()) {
      this.vergiss();
      this.phaseIntern.set('liest');
    }
    const funde = await suche;
    if (person !== this.anmeldung.person()?.id) {
      return;
    }
    const stapel = (this.stapel ??= new Stapel());
    const lesbar = funde.filter((fund): fund is Required<Fund> => !!fund.datei);
    for (const { pfad, datei } of lesbar) {
      stapel.warteschlange.push({ pfad, datei, kennung: kennung(stapel, pfad, datei) });
    }
    this.eigeneProbleme.update((bisher) => [
      ...bisher,
      ...funde.filter(({ datei }) => !datei).map(({ pfad }) => nichtLesbar(pfad)),
    ]);
    this.gesamt.update((bisher) => bisher + lesbar.length);
    this.bytes.update(
      (bisher) => bisher + lesbar.reduce((summe, { datei }) => summe + datei.size, 0),
    );
    if (lesbar.length) {
      this.phaseIntern.set('uebertraegt');
      while (stapel.unterwegs < GLEICHZEITIG && stapel.warteschlange.length) {
        void this.arbeite(stapel);
      }
    } else if (this.phase() === 'liest') {
      this.phaseIntern.set('fertig');
    }
  }

  /** Was schon ganz übertragen ist, bleibt. */
  brichAb() {
    if (this.stapel && this.phase() === 'uebertraegt') {
      this.abgebrochen.set(true);
      this.halteAn(this.stapel);
    }
  }

  /** Blendet das Ergebnis aus. */
  schliesse() {
    if (this.phase() === 'fertig') {
      this.vergiss();
    }
  }

  private vergiss() {
    if (this.stapel) {
      this.halteAn(this.stapel);
      this.stapel = undefined;
    }
    this.phaseIntern.set('ruht');
    this.gesamt.set(0);
    this.erledigt.set(0);
    this.bytes.set(0);
    this.bytesDa.set(0);
    this.unterbrochen.set(false);
    this.abgebrochen.set(false);
    this.stand.set(undefined);
    this.eigeneProbleme.set([]);
  }

  private halteAn(stapel: Stapel) {
    stapel.abgebrochen = true;
    stapel.warteschlange.length = 0;
    stapel.abbruch.next();
  }

  private async arbeite(stapel: Stapel) {
    stapel.unterwegs++;
    let posten: Posten | undefined;
    while (!stapel.abgebrochen && (posten = stapel.warteschlange.shift())) {
      const fertig = { bytes: 0 };
      try {
        await this.uebertrage(stapel, posten, fertig);
      } catch (fehler) {
        if (stapel.abgebrochen) {
          break;
        }
        const { pfad } = posten;
        const problem =
          fehler instanceof HttpErrorResponse
            ? { name: pfad, grund: fehlertext(fehler) as Problem['grund'] }
            : nichtLesbar(pfad);
        this.eigeneProbleme.update((bisher) => [...bisher, problem]);
      }
      if (stapel === this.stapel) {
        this.meldeDa(posten, fertig, posten.datei.size);
        this.erledigt.update((bisher) => bisher + 1);
      }
    }
    stapel.unterwegs--;
    if (!stapel.unterwegs) {
      await this.schliesseAb(stapel);
    }
  }

  private async uebertrage(stapel: Stapel, posten: Posten, fertig: { bytes: number }) {
    const { pfad, datei } = posten;
    for (let anfaenge = 1; ; anfaenge++) {
      const beginn = await this.beharrlich(stapel, () =>
        this.aenderung.sende('post', '/api/hochladungen', {
          inhalt: {
            stapel: stapel.id,
            name: pfad,
            kennung: posten.kennung,
            groesse: datei.size,
          },
        }),
      );
      const { id, stueck } = beginn;
      if (!id) {
        return;
      }
      try {
        let ab = beginn.empfangen;
        while (ab < datei.size) {
          this.meldeDa(posten, fertig, ab);
          // Erst lesen, dann senden: Scheitert das Lesen im Aufruf selbst, sieht es aus wie ein Verbindungsabriss.
          const inhalt = await datei.slice(ab, ab + stueck).arrayBuffer();
          if (!inhalt.byteLength) {
            throw new Error('Die Datei ist kürzer als zuvor');
          }
          const stelle = ab;
          ({ empfangen: ab } = await this.beharrlich(stapel, () =>
            this.sendeStueck(stapel, id, stelle, inhalt),
          ));
        }
        return;
      } catch (fehler) {
        const unbekannt = fehler instanceof HttpErrorResponse && fehler.status === 404;
        if (!unbekannt || anfaenge === ANFAENGE_HOECHSTENS) {
          throw fehler;
        }
      }
    }
  }

  private sendeStueck({ abbruch }: Stapel, id: string, ab: number, stueck: ArrayBuffer) {
    const antwort = this.http.put<Fortschritt>(`/api/hochladungen/${id}/inhalt`, stueck, {
      params: { ab },
      headers: { 'Content-Type': 'application/octet-stream' },
      timeout: STUECK_HOECHSTENS,
    });
    return firstValueFrom(antwort.pipe(takeUntil(abbruch)));
  }

  private meldeDa({ datei }: Posten, fertig: { bytes: number }, bytes: number) {
    const neu = Math.min(bytes, datei.size) - fertig.bytes;
    fertig.bytes += neu;
    this.bytesDa.update((bisher) => bisher + neu);
  }

  /** Versucht es so lange, bis jemand antwortet oder die Person abbricht. */
  private async beharrlich<T>(stapel: Stapel, aufruf: () => Promise<T>): Promise<T> {
    for (let versuch = 0; ; versuch++) {
      if (stapel.abgebrochen) {
        throw new Error('Abgebrochen');
      }
      try {
        const antwort = await aufruf();
        if (stapel === this.stapel) {
          this.unterbrochen.set(false);
        }
        return antwort;
      } catch (fehler) {
        if (stapel.abgebrochen || !istVoruebergehend(fehler)) {
          throw fehler;
        }
        this.unterbrochen.set(fehler.status !== 409);
        await warte(stapel, Math.min(1_000 * 2 ** versuch, WARTEN_HOECHSTENS));
      }
    }
  }

  private async schliesseAb(stapel: Stapel) {
    if (stapel.abgebrochen) {
      // Scheitert das, räumt das Backend nach ein paar Tagen selbst auf.
      await this.aenderung
        .sende('delete', '/api/hochladungen/stapel/{stapel}', { pfad: { stapel: stapel.id } })
        .catch(() => undefined);
    }
    if (stapel !== this.stapel || stapel.unterwegs) {
      return;
    }
    this.unterbrochen.set(false);
    this.phaseIntern.set('verarbeitet');
    // Kommt inzwischen etwas dazu, meldet sich dieser Stapel danach noch einmal.
    while (stapel === this.stapel && !stapel.unterwegs) {
      const [stand, weiter] = await this.frageNach(stapel);
      if (stapel !== this.stapel || stapel.unterwegs) {
        return;
      }
      this.stand.set(stand ?? this.stand());
      if (!weiter) {
        this.stapel = undefined;
        this.phaseIntern.set('fertig');
        return;
      }
      await new Promise((da) => setTimeout(da, TAKT));
    }
  }

  /** @returns den Stand und ob er sich noch ändert */
  private async frageNach({ id }: Stapel): Promise<[Stand | undefined, boolean]> {
    try {
      const stand = await firstValueFrom(this.http.get<Stand>(`/api/hochladungen/stapel/${id}`));
      this.unterbrochen.set(false);
      return [stand, stand.inArbeit > 0];
    } catch (fehler) {
      const voruebergehend = istVoruebergehend(fehler);
      this.unterbrochen.set(voruebergehend);
      return [undefined, voruebergehend];
    }
  }
}

/** `crypto.randomUUID` gibt es nur über HTTPS, im Heimnetz läuft die App oft ohne. */
function neueId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('');
  return hex.replace(/^(.{8})(.{4})(.{4})(.{4})/, '$1-$2-$3-$4-');
}

/** Daran erkennt das Backend eine angefangene Datei wieder, auch nach dem Neuladen der Seite. */
function kennung({ kennungen }: Stapel, pfad: string, { size, lastModified }: File) {
  const einfach = `${pfad}|${size}|${lastModified}`;
  let kennung = einfach;
  for (let nr = 2; kennungen.has(kennung); nr++) {
    kennung = `${einfach}#${nr}`; // Aus zwei verschiedenen Ordnern
  }
  kennungen.add(kennung);
  return kennung;
}

function nichtLesbar(name: string): Problem {
  return { name, grund: angabe('hochladen.fehler.nichtLesbar') as Problem['grund'] };
}

/** Keine Verbindung, das Backend startet neu, oder es schreibt noch, was über die abgerissene Verbindung kam. */
function istVoruebergehend(fehler: unknown): fehler is HttpErrorResponse {
  if (!(fehler instanceof HttpErrorResponse)) {
    return false;
  }
  const grund: Angabe | undefined = fehler.error?.text;
  return (
    [0, 502, 504].includes(fehler.status) ||
    (fehler.status === 503 && !grund) ||
    grund?.schluessel === 'hochladen.fehler.laeuftNoch'
  );
}

function warte({ abbruch }: Stapel, dauer: number) {
  return new Promise<void>((weiter) => {
    const uhr = setTimeout(fertig, dauer);
    const abo = abbruch.subscribe(fertig);
    function fertig() {
      clearTimeout(uhr);
      abo.unsubscribe();
      weiter();
    }
  });
}
