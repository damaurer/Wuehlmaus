import {
  Component,
  type ElementRef,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Dokument, kurzbeschreibung } from '../dokumente/besitzer';
import { begruende, llmMeint, ordnerpfad } from '../dokumente/einordnung';
import { Ersatzbetrieb } from '../dokumente/ersatzbetrieb';
import { Ordnerwahl } from '../dokumente/ordnerwahl';
import { ALLE, Personenwahl, vorfilter } from '../dokumente/personenwahl';
import { Vorschaubild } from '../dokumente/vorschaubild';
import { Hochladeknoepfe } from '../hochladen/hochladeknoepfe';
import { Hochladestand } from '../hochladen/hochladestand';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { OffeneVorschlaege } from './offene-vorschlaege';

type Vorschlag = components['schemas']['Vorschlag'];

const JE_TEIL = 50;
/** Statt der Nummer eines Dokuments, wenn das Formular für die ganze Auswahl gilt. */
const AUSWAHL = -1;

/**
 * Was die Wühlmaus eingeordnet hat und noch als Vorschlag gilt, Unsicheres zuerst. Niemand muss hier etwas
 * tun. Wessen Dokumente und welcher Teil der Liste es sind, steht in der Adresse.
 */
@Component({
  selector: 'app-eingang',
  imports: [
    Ersatzbetrieb,
    Hochladeknoepfe,
    Hochladestand,
    Knopf,
    Ordnerwahl,
    Personenwahl,
    RouterLink,
    Seite,
    Vorschaubild,
  ],
  templateUrl: './eingang.html',
  styleUrl: './eingang.css',
})
export class Eingang {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly aenderung = inject(Aenderung);
  private readonly offene = inject(OffeneVorschlaege);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly begruende = begruende;
  protected readonly llmMeint = llmMeint;
  protected readonly ordnerpfad = ordnerpfad;
  protected readonly tag = this.texte.tag;
  protected readonly alle = ALLE;
  protected readonly auswahl = AUSWAHL;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly ordner = computed(() => this.angaben().get('ordner') ?? undefined);
  protected readonly teil = computed(() => Math.max(1, Number(this.angaben().get('teil')) || 1));

  protected readonly liste = lies('/api/vorschlaege', () => ({
    suche: { ...vorfilter(this.wer()), ordner: this.ordner(), seite: this.teil() - 1 },
  }));
  protected readonly vorschlaege = computed(() =>
    this.liste.hasValue() ? this.liste.value().vorschlaege : [],
  );
  /** Ordner mit offenen Vorschlägen. Beim Laden bleiben die bisherigen stehen. */
  protected readonly ordnerliste = linkedSignal<
    components['schemas']['Vorschlagsordner'][] | undefined,
    components['schemas']['Vorschlagsordner'][]
  >({
    source: () => (this.liste.hasValue() ? this.liste.value().ordner : undefined),
    computation: (ordner, vorher) => ordner ?? vorher?.value ?? [],
  });
  protected readonly teile = computed(() =>
    this.liste.hasValue() ? Math.max(1, Math.ceil(this.liste.value().anzahl.offen / JE_TEIL)) : 1,
  );

  private readonly zustand = lies('/api/zustand');
  protected readonly ersatzbetrieb = computed(() =>
    this.zustand.hasValue() ? this.zustand.value().ersatzbetrieb : undefined,
  );

  /** Nummern der angekreuzten. Was nicht mehr in der Liste steht, ist auch nicht mehr gewählt. */
  protected readonly gewaehlt = linkedSignal<Vorschlag[], ReadonlySet<number>>({
    source: this.vorschlaege,
    computation: (vorschlaege, vorher) =>
      new Set(vorschlaege.map((v) => v.dokument.nummer).filter((nr) => vorher?.value.has(nr))),
  });
  protected readonly alleGewaehlt = computed(
    () => this.gewaehlt().size > 0 && this.gewaehlt().size === this.vorschlaege().length,
  );
  protected readonly auswahlAngaben = computed(() =>
    this.vorschlaege()
      .filter((v) => this.gewaehlt().has(v.dokument.nummer))
      .map(alsAuswahl),
  );
  /** Zu welchem Dokument das Formular offen ist oder `AUSWAHL`. */
  protected readonly offen = signal<number | undefined>(undefined);

  protected readonly laeuft = signal(false);
  /** Was zuletzt geschah. */
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');

  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.liste.hasValue()) {
      return this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    const { offen, unsicher } = this.liste.value().anzahl;
    return offen ? angabe('eingang.anzahl', { offen, unsicher }) : angabe('eingang.leer');
  });

  constructor() {
    // Ist ein Ordner durchgesehen, geht es mit allen weiter.
    effect(() => {
      if (
        this.liste.hasValue() &&
        this.ordner() &&
        !this.liste.value().ordner.some(({ id }) => id === this.ordner())
      ) {
        void this.router.navigate([], {
          queryParams: { ordner: null, teil: null },
          queryParamsHandling: 'merge',
          replaceUrl: true,
        });
      }
    });
    // Ist der letzte Teil erledigt, geht es vorn weiter.
    effect(() => {
      if (this.liste.hasValue() && this.teil() > this.teile()) {
        void this.router.navigate([], {
          queryParams: { teil: null },
          queryParamsHandling: 'merge',
          replaceUrl: true,
        });
      }
    });
  }

  protected kurz(dokument: Dokument) {
    return kurzbeschreibung(dokument, this.texte);
  }

  protected alsAuswahl(vorschlag: Vorschlag) {
    return [alsAuswahl(vorschlag)];
  }

  protected waehlePerson(wer: string | null) {
    this.vergiss();
    void this.router.navigate([], {
      queryParams: { wer, ordner: null, teil: null },
      queryParamsHandling: 'merge',
    });
  }

  protected waehleOrdner(ordner: string) {
    this.vergiss();
    void this.router.navigate([], {
      queryParams: { ordner: ordner || null, teil: null },
      queryParamsHandling: 'merge',
    });
  }

  protected kreuzeAn(nummer: number, an: boolean) {
    this.gewaehlt.update((vorher) => {
      const danach = new Set(vorher);
      if (an) {
        danach.add(nummer);
      } else {
        danach.delete(nummer);
      }
      return danach;
    });
    this.schliesseLeereAuswahl();
  }

  protected kreuzeAlleAn(an: boolean) {
    this.gewaehlt.set(new Set(an ? this.vorschlaege().map((v) => v.dokument.nummer) : []));
    this.schliesseLeereAuswahl();
  }

  private schliesseLeereAuswahl() {
    if (!this.gewaehlt().size && this.offen() === AUSWAHL) {
      this.offen.set(undefined);
    }
  }

  protected schalte(nummer: number) {
    this.vergiss();
    this.offen.update((offen) => (offen === nummer ? undefined : nummer));
  }

  protected async bestaetige(dokumente: components['schemas']['Auswahl'][]) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.vergiss();
    try {
      await this.aenderung.sende('post', '/api/vorschlaege/bestaetigung', {
        inhalt: { dokumente },
      });
      this.fertig(angabe('eingang.bestaetigt', { anzahl: dokumente.length }));
    } catch (fehler) {
      this.veraltet(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
      this.offene.ladeNeu();
    }
  }

  protected verschoben(anzahl: number) {
    this.fertig(angabe('eingang.verschoben', { anzahl }));
  }

  protected veraltet(grund: Angabe) {
    this.vergiss();
    this.fehler.set(grund);
    this.offen.set(undefined);
    this.liste.reload();
  }

  private fertig(ergebnis: Angabe) {
    this.vergiss();
    this.ergebnis.set(ergebnis);
    this.offen.set(undefined);
    this.gewaehlt.set(new Set());
    this.liste.reload();
    // Der angetippte Knopf verschwindet gleich mit seinem Dokument.
    this.meldung().nativeElement.focus();
  }

  private vergiss() {
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
  }
}

function alsAuswahl({ dokument, einordnung }: Vorschlag) {
  return { nummer: dokument.nummer, einordnung: einordnung.id };
}
