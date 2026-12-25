import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, type Params, Router } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { type Frist, Fristenliste } from './fristenliste';

const TITEL = {
  ZAHLUNG: angabe('frist.titel.rechnungen'),
  KUENDIGUNG: angabe('frist.titel.kuendigungen'),
  SONSTIGE: angabe('frist.titel'),
};
const ERKLAERUNG = {
  ZAHLUNG: angabe('frist.erklaerung.rechnungen'),
  KUENDIGUNG: angabe('frist.erklaerung.kuendigungen'),
  SONSTIGE: angabe('frist.erklaerung'),
};

/** Alle Fristen oder nur die einer Art. Welche, steht als `art` in der Route. */
@Component({
  selector: 'app-fristen',
  imports: [Fristenliste, Knopf, Personenwahl, Seite],
  template: `
    <app-seite [titel]="t(titel)">
      <p>{{ t(erklaerung) }}</p>
      @if (neuSeit(); as neuSeit) {
        <p>{{ t('frist.neue', { tag: tag(neuSeit) }) }}</p>
        <button type="button" app-knopf (click)="waehle({ neuSeit: null })">
          {{ t('frist.alle') }}
        </button>
      }
      <app-personenwahl fuerMich="danach" [wer]="wer()" (gewaehlt)="waehlePerson($event)" />
      <p role="status">{{ t(stand()) }}</p>
      <div role="alert">
        @if (liste.error(); as fehler) {
          <p class="hinweis">{{ t(fehlertext(fehler)) }}</p>
        }
      </div>
      @if (liste.hasValue()) {
        @if (liste.value().fristen.length && !erledigt()) {
          <p class="neben">{{ t('frist.kalender.hilfe') }}</p>
        }
        <app-fristenliste [fristen]="liste.value().fristen" (geaendert)="liste.reload()" />
        @if (!liste.value().fristen.length && !erledigt() && !neuSeit()) {
          <p class="neben">{{ t('frist.woher') }}</p>
          @if (wer() !== alle) {
            <button type="button" app-knopf (click)="waehlePerson(alle)">
              {{ t('frist.alleZeigen') }}
            </button>
          }
        }
      }
      <button type="button" app-knopf (click)="waehleErledigte(!erledigt())">
        {{ t(erledigt() ? 'frist.offeneZeigen' : 'frist.erledigteZeigen') }}
      </button>
    </app-seite>
  `,
  styleUrl: './ueberblick.css',
})
export class Fristen {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly tag = this.texte.tag;
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly angaben = toSignal(this.route.queryParamMap, { requireSync: true });
  private readonly art = this.route.snapshot.data['art'] as keyof typeof TITEL | undefined;

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly titel = TITEL[this.art ?? 'SONSTIGE'];
  protected readonly erklaerung = ERKLAERUNG[this.art ?? 'SONSTIGE'];
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);

  protected readonly erledigt = computed(() => this.angaben().get('erledigt') === 'true');
  /** Zeitpunkt, seit dem etwas für die Person neu ist. Hierher führt die Meldung beim Öffnen der App. */
  protected readonly neuSeit = computed(() => {
    const zeit = this.angaben().get('neuSeit');
    return this.erledigt() || !zeit || Number.isNaN(Date.parse(zeit)) ? undefined : zeit;
  });

  protected readonly liste = lies('/api/fristen', () => ({
    suche: {
      art: this.art,
      ...vorfilterMitFuerMich(this.wer()),
      erledigt: this.erledigt() || undefined,
      neuSeit: this.neuSeit(),
    },
  }));
  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.liste.hasValue()) {
      return this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    const { anzahl, fristen } = this.liste.value();
    if (!anzahl && this.erledigt()) {
      return angabe('frist.keineErledigt');
    }
    if (!anzahl) {
      return angabe('frist.leer');
    }
    return anzahl > fristen.length
      ? angabe('frist.erste', { anzahl, hoechstens: fristen.length })
      : angabe('frist.anzahl', { anzahl });
  });

  protected waehlePerson(wer: string | null) {
    this.waehle({ wer });
  }

  protected waehleErledigte(erledigt: boolean) {
    this.waehle({ erledigt: erledigt || null, neuSeit: null });
  }

  protected waehle(queryParams: Params) {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge' });
  }
}
