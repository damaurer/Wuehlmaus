import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { kalendertag, tag } from '../anmeldung/zeitpunkt';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import type { Dokument } from './besitzer';
import { beobachteEinlesestand } from './einlesestand';
import { MarkierterText, auszug } from './fundstelle';
import { Vorschaubild } from './vorschaubild';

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
    const zahl = (wert: number) => wert.toLocaleString('de-DE');
    return [
      wartend ? `${zahl(wartend)} von ${zahl(gefunden)} warten noch auf das Einlesen.` : '',
      gescheitert === 1
        ? 'Eine Datei ließ sich nicht lesen.'
        : gescheitert
          ? `${zahl(gescheitert)} Dateien ließen sich nicht lesen.`
          : '',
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
  protected readonly teile = computed(() =>
    !this.frage() && this.liste.hasValue() ? Math.ceil(this.liste.value().gesamt / JE_TEIL) : 1,
  );

  protected readonly meldung = computed(() => {
    if (this.quelle().isLoading()) {
      return this.frage() ? 'Wird gesucht …' : 'Dokumente werden geladen …';
    }
    if (!this.bereit()) {
      return '';
    }
    if (this.frage()) {
      const anzahl = this.zeilen().length;
      return anzahl === 0
        ? 'Nichts gefunden.'
        : anzahl === 1
          ? '1 Dokument gefunden'
          : `${anzahl} Dokumente gefunden, die besten zuerst`;
    }
    const gesamt = this.liste.hasValue() ? this.liste.value().gesamt : 0;
    return gesamt === 0
      ? 'Hier gibt es noch keine Dokumente.'
      : gesamt === 1
        ? '1 Dokument'
        : `${gesamt.toLocaleString('de-DE')} Dokumente, die neuesten zuerst`;
  });

  /** Von wem und von wann es ist. Steht das nicht fest, zählt, wann es in die Wühlmaus kam. */
  protected kurz({ absender, datum, erstelltAm }: Dokument) {
    return [absender, datum ? kalendertag(datum) : `Aufgenommen am ${tag(erstelltAm)}`]
      .filter(Boolean)
      .join(', ');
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
