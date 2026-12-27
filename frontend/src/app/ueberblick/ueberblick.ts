import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type SymbolName, Symbolbild } from '../bausteine/symbol';
import {
  ALLE,
  Personenwahl,
  VERANTWORTLICH,
  vorfilterMitFuerMich,
} from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Fristenliste } from './fristenliste';

interface Bereichslink {
  readonly name: Angabe;
  readonly stand: Angabe;
  readonly symbol: SymbolName;
  readonly adresse: string;
  readonly wer?: string;
  readonly jahr?: number;
}

const UMZUG = '/ueberblick/umzug';

/** Was als Nächstes ansteht, und darunter die Bereiche, in denen etwas steht. Leere erscheinen nicht. */
@Component({
  selector: 'app-ueberblick',
  imports: [Fristenliste, Knopf, Personenwahl, RouterLink, Seite, Symbolbild],
  templateUrl: './ueberblick.html',
  styleUrl: './ueberblick.css',
})
export class Ueberblick {
  protected readonly t = inject(Texte).t;
  private readonly router = inject(Router);
  private readonly ich = inject(Anmeldung).person;
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);

  protected readonly uebersicht = lies('/api/ueberblick', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));
  protected readonly fehler = this.uebersicht.error;
  protected readonly laedt = this.uebersicht.isLoading;
  protected readonly fristen = computed(() =>
    this.uebersicht.hasValue() ? this.uebersicht.value().fristen : undefined,
  );

  protected readonly bereiche = computed((): Bereichslink[] => {
    const wer = this.wer();
    return (this.uebersicht.hasValue() ? this.uebersicht.value().bereiche : []).map(
      ({ art, anzahl, jahr }) => {
        switch (art) {
          case 'FORMULARE':
            return {
              name: angabe('formulare.titel'),
              stand: angabe('ueberblick.formulare', { anzahl }),
              symbol: 'dokumente',
              adresse: '/ueberblick/formulare',
              // Auch diese Liste beginnt mit dem, was die Person selbst betrifft.
              wer: wer === VERANTWORTLICH ? undefined : wer,
            };
          case 'RECHNUNGEN':
            return {
              name: angabe('frist.titel.rechnungen'),
              stand: angabe('ueberblick.rechnungen', { anzahl }),
              symbol: 'dokumente',
              adresse: '/ueberblick/rechnungen',
              wer,
            };
          case 'VERTRAEGE':
            return {
              name: angabe('vertrag.titel'),
              stand: angabe('ueberblick.vertraege', { anzahl }),
              symbol: 'ueberblick',
              adresse: '/ueberblick/vertraege',
              wer,
            };
          case 'KONTEN':
            return {
              name: angabe('konten.titel'),
              stand: angabe('ueberblick.konten', { anzahl }),
              symbol: 'dokumente',
              adresse: '/ueberblick/konten',
              wer,
            };
          case 'REGELMAESSIG':
            return {
              name: angabe('erwartung.titel'),
              stand: angabe('ueberblick.regelmaessig', { anzahl }),
              symbol: 'ueberblick',
              adresse: '/ueberblick/regelmaessig',
              wer,
            };
          case 'VERGLEICH':
            return {
              name: angabe('vergleich.titel'),
              stand: angabe('ueberblick.vergleich', { anzahl }),
              symbol: 'ueberblick',
              adresse: '/ueberblick/vergleich',
              wer,
            };
          case 'STEUERMAPPE':
            return {
              name: angabe('steuer.titel'),
              stand: angabe('ueberblick.steuermappe', { anzahl, jahr: String(jahr) }),
              symbol: 'dokumente',
              adresse: '/ueberblick/steuermappe',
              wer,
              jahr,
            };
          case 'KAEUFE':
            return {
              name: angabe('kauf.titel'),
              stand: angabe('ueberblick.kaeufe', { anzahl }),
              symbol: 'dokumente',
              adresse: '/ueberblick/kaeufe',
              wer,
            };
          case 'UMZUG':
            return {
              name: angabe('umzug.titel'),
              stand: angabe('ueberblick.umzug', { anzahl }),
              symbol: 'dokumente',
              adresse: UMZUG,
            };
          case 'ABHEFTEN':
            return {
              name: angabe('abheften.titel'),
              stand: angabe('ueberblick.abheften', { anzahl }),
              symbol: 'eingang',
              adresse: '/eingang/abheften',
              // Diese Liste beginnt mit dem, worum sich die Person kümmert, nicht mit den eigenen.
              wer: wer === VERANTWORTLICH ? undefined : (wer ?? this.ich()?.id),
            };
        }
      },
    );
  });

  /** Läuft gerade ein Umzug und ist noch jemand offen, steht er schon bei den Bereichen. */
  protected readonly umzugFehlt = computed(
    () => !this.bereiche().some(({ adresse }) => adresse === UMZUG),
  );

  protected waehlePerson(wer: string | null) {
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }
}
