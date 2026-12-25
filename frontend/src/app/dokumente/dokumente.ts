import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Dokument, kurzbeschreibung } from './besitzer';
import { beobachteEinlesestand } from './einlesestand';
import { MarkierterText, auszug } from './fundstelle';
import { ALLE, Personenwahl, vorfilter } from './personenwahl';
import { Vorschaubild } from './vorschaubild';
import { type Angabe, Texte, angabe } from '../sprache/texte';

const JE_TEIL = 50;

/**
 * Dokumente suchen und durchblättern. Was gewählt ist, steht in der Adresse, damit „Zurück“ dorthin
 * führt: `frage`, `wer` (Id einer Person oder `alle`, sonst die eigenen, bei `neuSeit` die, um die sie sich kümmert), `ordner`, `neuSeit` und
 * `teil` der Liste. Eine Frage gilt immer für alle Ordner und auch für ältere Dokumente.
 */
@Component({
  selector: 'app-dokumente',
  imports: [Knopf, MarkierterText, Personenwahl, RouterLink, Seite, Vorschaubild],
  templateUrl: './dokumente.html',
  styleUrl: './dokumente.css',
})
export class Dokumente {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly teile = this.texte.teile;
  private readonly router = inject(Router);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly tag = this.texte.tag;
  protected readonly frage = computed(() => this.angaben().get('frage')?.trim() ?? '');
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly ordner = computed(() =>
    this.frage() ? undefined : (this.angaben().get('ordner') ?? undefined),
  );
  /** Zeitpunkt, seit dem etwas für die Person neu ist. Hierher führt die Meldung beim Öffnen der App. */
  protected readonly neuSeit = computed(() => {
    const zeit = this.angaben().get('neuSeit');
    return this.frage() || !zeit || Number.isNaN(Date.parse(zeit)) ? undefined : zeit;
  });
  protected readonly teil = computed(() => Math.max(1, Number(this.angaben().get('teil')) || 1));

  private readonly einlesestand = beobachteEinlesestand();
  /** Was gerade noch fehlt, damit niemand vergeblich sucht. */
  protected readonly einlesen = computed(() => {
    if (!this.einlesestand.hasValue()) {
      return undefined;
    }
    const { gefunden, wartend, gescheitert } = this.einlesestand.value();
    return [
      wartend ? this.t('suche.wartend', { wartend, gefunden }) : '',
      gescheitert ? this.t('suche.gescheitert', { anzahl: gescheitert }) : '',
    ]
      .filter(Boolean)
      .join(' ');
  });

  protected readonly liste = lies('/api/dokumente', () =>
    this.frage()
      ? undefined
      : {
          suche: {
            ...vorfilter(this.wer()),
            verzeichnis: this.ordner(),
            neuSeit: this.neuSeit(),
            seite: this.teil() - 1,
          },
        },
  );
  protected readonly suche = lies('/api/suche', () =>
    this.frage() ? { suche: { ...vorfilter(this.wer()), frage: this.frage() } } : undefined,
  );
  protected readonly quelle = computed(() => (this.frage() ? this.suche : this.liste));
  protected readonly bereit = computed(() =>
    this.frage() ? this.suche.hasValue() : this.liste.hasValue(),
  );

  protected readonly zeilen = computed(() => {
    if (this.frage()) {
      return this.suche.hasValue()
        ? this.suche.value().treffer.map(({ dokument, stellen }) => {
            const beste = stellen.at(0);
            return {
              dokument,
              seite: beste?.seite,
              auszug: beste && auszug(beste.text, beste.marken),
            };
          })
        : [];
    }
    return this.liste.hasValue()
      ? this.liste.value().dokumente.map((dokument) => ({
          dokument,
          seite: undefined,
          auszug: undefined,
        }))
      : [];
  });

  protected readonly nurWortlaut = computed(
    () => this.suche.hasValue() && this.suche.value().nurWortlaut,
  );
  protected readonly anzahlTeile = computed(() =>
    !this.frage() && this.liste.hasValue() ? Math.ceil(this.liste.value().gesamt / JE_TEIL) : 1,
  );

  protected readonly meldung = computed((): Angabe | undefined => {
    if (this.quelle().isLoading()) {
      return angabe(this.frage() ? 'suche.wirdGesucht' : 'suche.wirdGeladen');
    }
    if (!this.bereit()) {
      return undefined;
    }
    if (this.frage()) {
      const anzahl = this.zeilen().length;
      return anzahl ? angabe('suche.gefunden', { anzahl }) : angabe('suche.nichts');
    }
    const anzahl = this.liste.hasValue() ? this.liste.value().gesamt : 0;
    if (!anzahl) {
      return angabe(this.neuSeit() ? 'suche.nichtsNeues' : 'suche.nochKeine');
    }
    return angabe('suche.anzahl', { anzahl });
  });

  protected kurz(dokument: Dokument) {
    return kurzbeschreibung(dokument, this.texte);
  }

  protected sucheNach(ereignis: Event, frage: string) {
    ereignis.preventDefault();
    if (frage.trim() === this.frage()) {
      this.quelle().reload();
    }
    this.waehle({ frage: frage.trim() || null, ordner: null, neuSeit: null });
  }

  protected waehle(angaben: {
    frage?: string | null;
    wer?: string | null;
    ordner?: string | null;
    neuSeit?: string | null;
  }) {
    void this.router.navigate([], {
      queryParams: { ...angaben, teil: null },
      queryParamsHandling: 'merge',
    });
  }
}
