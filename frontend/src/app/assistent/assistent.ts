import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  DOCUMENT,
  ElementRef,
  afterRenderEffect,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
  viewChildren,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { wessen } from '../dokumente/besitzer';
import { Dokumentkarte } from '../dokumente/dokumentkarte';
import { Faktkarte } from '../dokumente/faktkarte';
import { Hochladeknoepfe } from '../hochladen/hochladeknoepfe';
import { Hochladestand } from '../hochladen/hochladestand';
import { Heimnetz } from '../rahmen/heimnetz';
import { Aktionskarte } from './aktionskarte';
import { Antworttext } from './antworttext';
import { Websuchkarte } from './websuchkarte';
import { type Karte, type Nachricht, type Weckstand, verfolge } from './antwortstrom';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Gespraech = components['schemas']['Gespraech'];

/** So nah am Ende der Seite gilt die Ansicht als ganz unten. */
const NAHE = 80;

/** Mehr Karten füllen am Handy mehrere Bildschirme. */
const KARTEN_HOECHSTENS = 3;

/** So viele Zeichen nimmt die Suche in den Dokumenten an. */
const FRAGE_HOECHSTENS = 500;

/** Auf Deutsch, denn Aufträge versteht der Assistent nur so. */
const BEISPIELE = [
  '„Öffne Dokument 12“',
  '„Wie weit ist das Einlesen?“',
  '„Wo sind die Einstellungen?“',
  '„Benenne Dokument 12 in Mietvertrag um“',
];

/** Diesen Satz schreibt das LLM laut seiner Anweisung im Backend, wenn es keine Antwort findet. */
const NICHTS_GEFUNDEN = 'Dazu habe ich nichts gefunden.';

/**
 * Wer das Gespräch lädt, während eine Antwort endet, bekommt sie vielleicht noch als unfertig. Was der Strom schon
 * fertig geliefert hat, bleibt dann stehen, sonst würde niemand mehr auf ihr Ende warten.
 */
function mitFertigen(geladen: Gespraech, bisher: Gespraech | undefined): Gespraech {
  const fertige = new Map(
    bisher?.nachrichten
      .filter(({ zustand }) => zustand !== 'LAEUFT')
      .map((nachricht) => [nachricht.id, nachricht]),
  );
  return {
    ...geladen,
    nachrichten: geladen.nachrichten.map((nachricht) =>
      nachricht.zustand === 'LAEUFT' ? (fertige.get(nachricht.id) ?? nachricht) : nachricht,
    ),
  };
}

/** Gespräche mit dem Assistenten. Welches offen ist, steht als `gespraech` in der Adresse. */
@Component({
  selector: 'app-assistent',
  imports: [
    Aktionskarte,
    Antworttext,
    Dokumentkarte,
    Faktkarte,
    Hochladeknoepfe,
    Hochladestand,
    Knopf,
    RouterLink,
    Seite,
    Websuchkarte,
  ],
  templateUrl: './assistent.html',
  styleUrl: './assistent.css',
  host: { '(window:scroll)': 'merkeStelle()' },
})
export class Assistent {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly aenderung = inject(Aenderung);
  private readonly heimnetz = inject(Heimnetz);
  private readonly fenster = inject(DOCUMENT).defaultView!;
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly tag = this.texte.tag;
  protected readonly fehlertext = fehlertext;
  protected readonly wessen = wessen;
  protected readonly id = computed(() => this.angaben().get('gespraech') ?? undefined);

  protected readonly beispiele = computed(() => this.texte.aufzaehlung(BEISPIELE, 'disjunction'));

  protected readonly liste = lies('/api/gespraeche');
  protected readonly quelle = lies('/api/gespraeche/{id}', () => {
    const id = this.id();
    return id ? { pfad: { id } } : undefined;
  });
  private readonly zustand = lies('/api/zustand');
  /** Warum gerade das Ersatzmodell antwortet. */
  protected readonly ersatzmodell = computed(() =>
    this.zustand.hasValue() ? this.zustand.value().ersatzmodell : undefined,
  );
  /** Er schläft nur, eine Frage weckt ihn. */
  protected readonly pcSchlaeft = computed(() => {
    const llmPc = this.zustand.hasValue() ? this.zustand.value().ersatzbetrieb?.llmPc : undefined;
    return llmPc !== undefined && !llmPc.faehrtHoch;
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
      [geladen && mitFertigen(geladen, vorher?.value), vorher?.value].find(
        (gespraech) => gespraech && gespraech.id === id,
      ),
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
  /** Steht nur da, solange die Antwort auf den LLM-PC wartet. */
  protected readonly wecken = signal<Weckstand | undefined>(undefined);

  /** Am Handy ist die Liste erst auf Wunsch zu sehen. */
  protected readonly listeOffen = signal(false);
  protected readonly loeschtNach = signal(false);
  protected readonly sendet = signal(false);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  /** Je Nachricht einer. */
  private readonly eintraege = viewChildren<ElementRef<HTMLElement>>('eintrag');
  private folgt = true;
  private gezeigt?: string;

  constructor() {
    effect(() => {
      this.id();
      this.listeOffen.set(false);
      this.loeschtNach.set(false);
      this.fehler.set(undefined);
      this.meldung.set(undefined);
    });

    effect((beimEnde) => {
      const laufend = this.laufend();
      this.entsteht.set('');
      this.wecken.set(undefined);
      if (laufend) {
        this.meldung.set(angabe('chat.antwortet'));
        beimEnde(
          verfolge(laufend.gespraech, laufend.nachricht, {
            karten: (karten) => this.zeige(laufend.nachricht, karten),
            wecken: (stand) => {
              this.wecken.set(stand.beginn ? stand : undefined);
              this.meldung.set(angabe(stand.beginn ? 'chat.wecken.titel' : 'chat.antwortet'));
            },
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
      this.wecken();
      if (gespraech && (this.folgt || this.gezeigt !== gespraech.id)) {
        const frage = this.eintraege().at(gespraech.nachrichten.length - 2);
        if (frage && gespraech.nachrichten.at(-1)?.fakten.length) {
          // Der Wert steht oben in der Antwort. Vom Ende der Seite aus wäre er am Handy nicht zu sehen.
          frage.nativeElement.scrollIntoView({ block: 'start' });
        } else {
          this.fenster.scrollTo({ top: this.fenster.document.documentElement.scrollHeight });
        }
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
    if (await this.sende(feld.value.trim())) {
      feld.value = '';
    }
  }

  /** Dasselbe geht auch, indem man es schreibt. Verstanden wird es nur auf Deutsch. */
  protected sucheBeiAllen() {
    return this.sende('Suche bei allen');
  }

  /** Daraus wird nur eine Karte mit dem Suchtext. Ins Web geht erst etwas, wenn die Person dort sucht. */
  protected sucheImWeb() {
    return this.sende('Suche das im Web');
  }

  /** @returns ob die Nachricht angekommen ist */
  private async sende(text: string) {
    if (!text || this.sendet() || this.laufend()) {
      return false;
    }
    this.sendet.set(true);
    this.fehler.set(undefined);
    const id = this.id();
    try {
      const gespraech = id
        ? await this.aenderung.sende('post', '/api/gespraeche/{id}/fragen', {
            pfad: { id },
            inhalt: { text },
          })
        : await this.aenderung.sende('post', '/api/gespraeche', { inhalt: { text } });
      this.liste.reload();
      // Vielleicht ist inzwischen ein anderes Gespräch offen.
      if (this.id() === id) {
        this.folgt = true;
        this.gespraech.set(gespraech);
        if (!id) {
          await this.router.navigate([], { queryParams: { gespraech: gespraech.id } });
        }
      }
      return true;
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      return false;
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

  /** Nicht länger auf den LLM-PC warten. */
  protected async antworteKurz() {
    const laufend = this.laufend();
    if (laufend) {
      await this.versuche(() =>
        this.aenderung.sende('post', '/api/gespraeche/{id}/antworten/{nachricht}/kurz', {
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

  /**
   * Womit die App gesucht hat. Solange das nicht feststeht, die Frage, so lang, wie die Suche sie nimmt. Bei
   * einem Auftrag gab es nichts zu suchen.
   */
  protected frageZu(gespraech: Gespraech, antwort: Nachricht) {
    if (antwort.auftrag) {
      return undefined;
    }
    const stelle = gespraech.nachrichten.indexOf(antwort);
    return (
      antwort.gesucht?.text ?? gespraech.nachrichten[stelle - 1]?.text.slice(0, FRAGE_HOECHSTENS)
    );
  }

  /** Der eine feste Satz, den das LLM schreibt. Er lässt sich übersetzen. */
  protected fandNichts({ text }: Nachricht) {
    return text === NICHTS_GEFUNDEN;
  }

  /** Womit die App eine Frage selbst beantwortet hat, und was es dazu sonst noch gibt. */
  protected faktenVon({ fakten }: Nachricht) {
    return {
      antwort: fakten.filter((fakt) => !fakt.weiterer),
      weitere: fakten.filter((fakt) => fakt.weiterer),
    };
  }

  /** Zu einer Nummer, die das LLM jemand anderem zugeschrieben hat. */
  protected wemGehoert({ wert, personen }: Nachricht['umgehaengte'][number]) {
    return personen.length
      ? this.t('chat.fakt.umgehaengt.personen', {
          wert,
          namen: this.texte.aufzaehlung(personen),
        })
      : this.t('chat.fakt.umgehaengt.niemand', { wert });
  }

  /** In wessen Dokumenten gesucht wurde. Bei den eigenen steht es nur da, wenn sich nichts fand. */
  protected gesuchtBei({ gesucht, beleglage }: Nachricht) {
    switch (gesucht?.umfang) {
      case 'ALLE':
        return this.t('chat.gesuchtBei.alle');
      case 'PERSONEN':
        return this.t('chat.gesuchtBei.personen', {
          namen: this.texte.aufzaehlung(gesucht.personen),
        });
      case 'EIGENE':
        return beleglage === 'NICHTS_GEFUNDEN' ? this.t('chat.gesuchtBei.eigene') : undefined;
      default:
        return undefined;
    }
  }

  /** Immer, wenn sich nichts fand. Ob es woanders etwas gibt, weiß die App hier noch nicht. */
  protected kannBeiAllenSuchen(gespraech: Gespraech, antwort: Nachricht) {
    return (
      antwort.beleglage === 'NICHTS_GEFUNDEN' &&
      antwort.gesucht !== undefined &&
      antwort.gesucht.umfang !== 'ALLE' &&
      antwort === gespraech.nachrichten.at(-1)
    );
  }

  /** Wenn die Dokumente die Frage nicht beantworten und der Verwalter die Websuche eingeschaltet hat. */
  protected kannImWebSuchen(gespraech: Gespraech, antwort: Nachricht) {
    return (
      (antwort.beleglage === 'NICHTS_GEFUNDEN' || antwort.beleglage === 'OHNE_QUELLE') &&
      this.zustand.hasValue() &&
      this.zustand.value().websuche &&
      antwort === gespraech.nachrichten.at(-1)
    );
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
      this.meldung.set(angabe('chat.gefundenUndAntwortet', { anzahl: karten.length }));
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
    this.zustand.reload();
    this.ersetze(antwort.id, () => antwort);
    this.meldung.set(
      angabe(antwort.zustand === 'FERTIG' ? 'chat.antwortDa' : 'chat.antwortUnvollstaendig'),
    );
  }

  private async versuche(arbeit: () => Promise<unknown>) {
    this.fehler.set(undefined);
    try {
      await arbeit();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
