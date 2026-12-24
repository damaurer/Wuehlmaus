import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';

import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import type { Dokument } from './besitzer';
import { beobachteEinlesestand } from './einlesestand';
import { MarkierterText, auszug } from './fundstelle';
import { Vorschaubild } from './vorschaubild';
import { type Angabe, Texte, angabe } from '../sprache/texte';

const JE_TEIL = 50;
const ALLE = 'alle';

/**
 * Dokumente suchen und durchblättern. Was gewählt ist, steht in der Adresse, damit „Zurück“ dorthin
 * führt: `frage`, `wer` (Id einer Person oder `alle`, sonst die eigenen), `ordner` und `teil` der
 * Liste. Eine Frage gilt immer für alle Ordner.
 */
@Component({
  selector: 'app-dokumente',
  imports: [Knopf, MarkierterText, RouterLink, Seite, Vorschaubild],
  templateUrl: './dokumente.html',
  styleUrl: './dokumente.css',
})
export class Dokumente {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly teile = this.texte.teile;
  private readonly router = inject(Router);
  private readonly ich = inject(Anmeldung).person;
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly frage = computed(() => this.angaben().get('frage')?.trim() ?? '');
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly ordner = computed(() =>
    this.frage() ? undefined : (this.angaben().get('ordner') ?? undefined),
  );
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

  private readonly vorfilter = computed(() =>
    this.wer() === ALLE ? { alle: true } : { besitzer: this.wer() },
  );

  private readonly personen = lies('/api/personen/namen');
  protected readonly andere = computed(() =>
    this.personen.hasValue() ? this.personen.value().filter((p) => p.id !== this.ich()?.id) : [],
  );

  protected readonly liste = lies('/api/dokumente', () =>
    this.frage()
      ? undefined
      : {
          suche: { ...this.vorfilter(), verzeichnis: this.ordner(), seite: this.teil() - 1 },
        },
  );
  protected readonly suche = lies('/api/suche', () =>
    this.frage() ? { suche: { ...this.vorfilter(), frage: this.frage() } } : undefined,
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
    return anzahl ? angabe('suche.anzahl', { anzahl }) : angabe('suche.nochKeine');
  });

  /** Von wem und von wann es ist. Steht das nicht fest, zählt, wann es in die Wühlmaus kam. */
  protected kurz({ absender, datum, erstelltAm }: Dokument) {
    const zeit = datum
      ? this.texte.kalendertag(datum)
      : this.t('dokument.aufgenommenAm', { tag: this.texte.tag(erstelltAm) });
    return absender ? this.t('suche.kurz', { absender, zeit }) : zeit;
  }

  protected sucheNach(ereignis: Event, frage: string) {
    ereignis.preventDefault();
    if (frage.trim() === this.frage()) {
      this.quelle().reload();
    }
    this.waehle({ frage: frage.trim() || null, ordner: null });
  }

  protected waehle(angaben: {
    frage?: string | null;
    wer?: string | null;
    ordner?: string | null;
  }) {
    void this.router.navigate([], {
      queryParams: { ...angaben, teil: null },
      queryParamsHandling: 'merge',
    });
  }
}
