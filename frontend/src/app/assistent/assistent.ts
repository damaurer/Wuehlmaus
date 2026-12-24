import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  DOCUMENT,
  afterRenderEffect,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { tag } from '../anmeldung/zeitpunkt';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Dokumentkarte } from '../dokumente/dokumentkarte';
import { Heimnetz } from '../rahmen/heimnetz';
import { Antworttext } from './antworttext';
import { type Karte, type Nachricht, verfolge } from './antwortstrom';

type Gespraech = components['schemas']['Gespraech'];

/** So nah am Ende der Seite gilt die Ansicht als ganz unten. */
const NAHE = 80;

/** Mehr Karten füllen am Handy mehrere Bildschirme. */
const KARTEN_HOECHSTENS = 3;

/** So viele Zeichen nimmt die Suche in den Dokumenten an. */
const FRAGE_HOECHSTENS = 500;

/** Gespräche mit dem Assistenten. Welches offen ist, steht als `gespraech` in der Adresse. */
@Component({
  selector: 'app-assistent',
  imports: [Antworttext, Dokumentkarte, Knopf, RouterLink, Seite],
  templateUrl: './assistent.html',
  styleUrl: './assistent.css',
  host: { '(window:scroll)': 'merkeStelle()' },
})
export class Assistent {
  private readonly router = inject(Router);
  private readonly aenderung = inject(Aenderung);
  private readonly heimnetz = inject(Heimnetz);
  private readonly fenster = inject(DOCUMENT).defaultView!;
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly tag = tag;
  protected readonly fehlertext = fehlertext;
  protected readonly id = computed(() => this.angaben().get('gespraech') ?? undefined);

  protected readonly liste = lies('/api/gespraeche');
  protected readonly quelle = lies('/api/gespraeche/{id}', () => {
    const id = this.id();
    return id ? { pfad: { id } } : undefined;
  });
  protected readonly fehlt = computed(() => {
    const fehler = this.quelle.error();
    return fehler instanceof HttpErrorResponse && (fehler.status === 404 || fehler.status === 400);
  });

  /** Bleibt stehen, wenn das Neuladen scheitert, und nimmt auch auf, was Fragen und Antworten liefern. */
  protected readonly gespraech = linkedSignal<
    { id?: string; geladen?: Gespraech },
    Gespraech | undefined
  >({
    source: () => ({
      id: this.id(),
      geladen: this.quelle.hasValue() ? this.quelle.value() : undefined,
    }),
    computation: ({ id, geladen }, vorher) =>
      [geladen, vorher?.value].find((gespraech) => gespraech && gespraech.id === id),
  });

  /** Die Antwort, die gerade entsteht. */
  protected readonly laufend = computed(
    () => {
      const gespraech = this.gespraech();
      const letzte = gespraech?.nachrichten.at(-1);
      return gespraech && letzte?.zustand === 'LAEUFT' && !this.fehlt()
        ? { gespraech: gespraech.id, nachricht: letzte.id }
        : undefined;
    },
    { equal: (a, b) => a?.nachricht === b?.nachricht },
  );
  protected readonly entsteht = signal('');

  /** Am Handy ist die Liste erst auf Wunsch zu sehen. */
  protected readonly listeOffen = signal(false);
  protected readonly loeschtNach = signal(false);
  protected readonly sendet = signal(false);
  protected readonly fehler = signal('');
  protected readonly meldung = signal('');

  private folgt = true;
  private gezeigt?: string;

  constructor() {
    effect(() => {
      this.id();
      this.listeOffen.set(false);
      this.loeschtNach.set(false);
      this.fehler.set('');
      this.meldung.set('');
    });

    effect((beimEnde) => {
      const laufend = this.laufend();
      this.entsteht.set('');
      if (laufend) {
        this.meldung.set('Die Wühlmaus antwortet …');
        beimEnde(
          verfolge(laufend.gespraech, laufend.nachricht, {
            karten: (karten) => this.zeige(laufend.nachricht, karten),
            text: (neu, ab) => this.entsteht.update((bisher) => bisher.slice(0, ab) + neu),
            ende: (nachricht) => this.uebernimm(nachricht),
            gestoert: () => {
              this.heimnetz.pruefe();
              this.quelle.reload();
            },
          }),
        );
      }
    });

    // Neues erscheint unten. Wer hochgeblättert hat, bleibt, wo er ist.
    afterRenderEffect(() => {
      const gespraech = this.gespraech();
      this.entsteht();
      if (gespraech && (this.folgt || this.gezeigt !== gespraech.id)) {
        this.fenster.scrollTo({ top: this.fenster.document.documentElement.scrollHeight });
      }
      this.gezeigt = gespraech?.id;
    });
  }

  protected merkeStelle() {
    const { scrollHeight } = this.fenster.document.documentElement;
    this.folgt = this.fenster.scrollY + this.fenster.innerHeight >= scrollHeight - NAHE;
  }

  /** Auf Geräten mit Tastatur schickt die Eingabetaste ab, am Handy beginnt sie eine neue Zeile. */
  protected taste(ereignis: Event, feld: HTMLTextAreaElement) {
    const { shiftKey, isComposing } = ereignis as KeyboardEvent;
    if (!shiftKey && !isComposing && this.fenster.matchMedia('(pointer: fine)').matches) {
      ereignis.preventDefault();
      void this.frage(feld);
    }
  }

  protected async frage(feld: HTMLTextAreaElement) {
    const text = feld.value.trim();
    if (!text || this.sendet() || this.laufend()) {
      return;
    }
    this.sendet.set(true);
    this.fehler.set('');
    const id = this.id();
    try {
      const gespraech = id
        ? await this.aenderung.sende('post', '/api/gespraeche/{id}/fragen', {
            pfad: { id },
            inhalt: { text },
          })
        : await this.aenderung.sende('post', '/api/gespraeche', { inhalt: { text } });
      feld.value = '';
      this.liste.reload();
      // Vielleicht ist inzwischen ein anderes Gespräch offen.
      if (this.id() === id) {
        this.folgt = true;
        this.gespraech.set(gespraech);
        if (!id) {
          await this.router.navigate([], { queryParams: { gespraech: gespraech.id } });
        }
      }
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.sendet.set(false);
    }
  }

  protected async brichAb() {
    const laufend = this.laufend();
    if (laufend) {
      await this.versuche(() =>
        this.aenderung.sende('post', '/api/gespraeche/{id}/antworten/{nachricht}/abbruch', {
          pfad: { id: laufend.gespraech, nachricht: laufend.nachricht },
        }),
      );
    }
  }

  protected async loesche(id: string) {
    await this.versuche(async () => {
      await this.aenderung.sende('delete', '/api/gespraeche/{id}', { pfad: { id } });
      this.liste.reload();
      await this.router.navigate([], { queryParams: {} });
    });
  }

  /** Die Frage zu einer Antwort, so lang, wie die Suche sie nimmt. */
  protected frageZu(gespraech: Gespraech, antwort: Nachricht) {
    const stelle = gespraech.nachrichten.indexOf(antwort);
    return gespraech.nachrichten[stelle - 1]?.text.slice(0, FRAGE_HOECHSTENS);
  }

  /**
   * Welche Karten gleich zu sehen sind. Nennt die Antwort Quellen, sind es diese. Hat sich nichts gefunden, sind
   * alle nur auf Wunsch zu sehen, denn sie enthalten die Antwort nicht.
   */
  protected auswahlVon({ karten, beleglage }: Nachricht) {
    const quellen = karten.filter((karte) => karte.quelle);
    const gezeigt = quellen.length
      ? quellen
      : beleglage === 'NICHTS_GEFUNDEN'
        ? []
        : karten.slice(0, KARTEN_HOECHSTENS);
    return {
      gezeigt,
      quellen: quellen.length > 0,
      weitere: karten.filter((karte) => !gezeigt.includes(karte)),
    };
  }

  private zeige(nachricht: string, karten: Karte[]) {
    this.ersetze(nachricht, (bisher) => ({ ...bisher, karten }));
    if (karten.length) {
      this.meldung.set(
        `${karten.length === 1 ? 'Ein Dokument' : `${karten.length} Dokumente`} gefunden. Die Wühlmaus antwortet …`,
      );
    }
  }

  private ersetze(nachricht: string, neu: (bisher: Nachricht) => Nachricht) {
    this.gespraech.update(
      (gespraech) =>
        gespraech && {
          ...gespraech,
          nachrichten: gespraech.nachrichten.map((n) => (n.id === nachricht ? neu(n) : n)),
        },
    );
  }

  private uebernimm(antwort: Nachricht) {
    this.ersetze(antwort.id, () => antwort);
    this.meldung.set(
      antwort.zustand === 'FERTIG' ? 'Die Antwort ist da.' : 'Die Antwort ist unvollständig.',
    );
  }

  private async versuche(arbeit: () => Promise<unknown>) {
    this.fehler.set('');
    try {
      await arbeit();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
