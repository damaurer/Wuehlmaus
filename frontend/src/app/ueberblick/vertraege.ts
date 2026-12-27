import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { besitzerVon } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { Texte } from '../sprache/texte';
import { type Vertrag, fehltText, lage, monatlich } from './vertragstexte';

/** Alle Verträge und Abos mit Kosten und Kündigungstag. Was sich nicht ergab, ist gekennzeichnet. */
@Component({
  selector: 'app-vertraege',
  imports: [Knopf, NgTemplateOutlet, Personenwahl, RouterLink, Seite],
  templateUrl: './vertraege.html',
  styleUrls: ['./ueberblick.css', './vertraege.css'],
})
export class Vertraege {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly beendeteOffen = signal(false);

  protected readonly liste = lies('/api/vertraege', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));

  protected wem({ dokument }: Vertrag) {
    const wer = besitzerVon(dokument, this.texte);
    return dokument.absender ? `${dokument.absender} · ${wer}` : wer;
  }

  protected zeile(vertrag: Vertrag) {
    const [wichtig, dann] = lage(vertrag, this.texte);
    const kuendigung = vertrag.kuendigung;
    return {
      wem: this.wem(vertrag),
      kosten: monatlich(vertrag, this.texte),
      wichtig,
      dann: kuendigung?.jederzeit ? undefined : dann,
      tage: kuendigung?.jederzeit ? undefined : kuendigung?.tage,
      // Zu einem beendeten braucht niemand mehr etwas zu ergänzen.
      fehlt: ['LAEUFT', 'ENDET'].includes(vertrag.zustand)
        ? fehltText(vertrag, this.texte)
        : undefined,
    };
  }

  protected waehlePerson(wer: string | null) {
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }
}
