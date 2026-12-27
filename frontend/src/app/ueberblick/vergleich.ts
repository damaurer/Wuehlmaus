import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { besitzerVon } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Abrechnungsvergleich } from './abrechnungsvergleich';
import { Preiserhoehung } from './preiserhoehung';

/** Neue Abrechnungen neben ihrem Vorgänger und Verträge, die teurer geworden sind. */
@Component({
  selector: 'app-vergleich',
  imports: [Abrechnungsvergleich, Knopf, Personenwahl, Preiserhoehung, RouterLink, Seite],
  templateUrl: './vergleich.html',
  styleUrls: ['./ueberblick.css', './vergleich.css'],
})
export class Vergleich {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly besitzerVon = besitzerVon;
  protected readonly alle = ALLE;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly liste = lies('/api/vergleiche', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));

  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.liste.hasValue()) {
      return this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    const { abrechnungen, preise } = this.liste.value();
    if (!abrechnungen.length && !preise.length) {
      return angabe('vergleich.leer');
    }
    const auffaellige = abrechnungen.filter(({ auffaellig }) => auffaellig).length;
    return angabe('vergleich.anzahl', { anzahl: auffaellige + preise.length });
  });

  protected waehlePerson(wer: string | null) {
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }
}
