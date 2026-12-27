import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, type Params, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { Texte } from '../sprache/texte';
import { geld } from './geld';

/** So viele Jahre stehen zur Wahl. Älteres liefert kaum eine Bank. */
const JAHRE = 11;

/** Was die Kontoexporte enthalten: Summen und Buchungen, für alle oder einen Empfänger, und die Exporte selbst. */
@Component({
  selector: 'app-konten',
  imports: [Knopf, Personenwahl, RouterLink, Seite],
  templateUrl: './konten.html',
  styleUrls: ['./ueberblick.css', './vertraege.css', './konten.css'],
})
export class Konten {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly jahre = Array.from({ length: JAHRE }, (_, i) =>
    String(new Date().getFullYear() - i),
  );
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly suche = computed(() => this.angaben().get('suche') ?? '');
  protected readonly jahr = computed(() => {
    const jahr = this.angaben().get('jahr') ?? '';
    return this.jahre.includes(jahr) ? jahr : '';
  });

  protected readonly uebersicht = lies('/api/kontobewegungen', () => ({
    suche: {
      ...vorfilterMitFuerMich(this.wer()),
      suche: this.suche() || undefined,
      von: this.jahr() ? `${this.jahr()}-01-01` : undefined,
      bis: this.jahr() ? `${this.jahr()}-12-31` : undefined,
    },
  }));

  protected readonly ohneZuordnung = computed(() =>
    this.uebersicht.hasValue()
      ? this.uebersicht.value().exporte.filter(({ zustand }) => zustand === 'ZUORDNUNG_FEHLT')
      : [],
  );

  protected betrag({ betrag, waehrung }: components['schemas']['Kontobuchung']) {
    return geld(this.texte, betrag, waehrung, 'exceptZero');
  }

  protected summe(betrag: number, waehrung: string) {
    return geld(this.texte, betrag, waehrung);
  }

  protected sucheNach(ereignis: Event, suche: string, jahr: string) {
    ereignis.preventDefault();
    this.waehle({ suche: suche.trim() || null, jahr: jahr || null });
  }

  protected waehle(queryParams: Params) {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge' });
  }
}
