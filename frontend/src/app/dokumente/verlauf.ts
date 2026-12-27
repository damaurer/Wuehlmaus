import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Personenwahl, vorfilter } from './personenwahl';
import { Verlaufsliste } from './verlaufsliste';

/**
 * Was mit den Dokumenten geschehen ist. Was gewählt ist, steht in der Adresse: `wer` wie bei den
 * Dokumenten, `nurPersonen`, `dokument` für die Nummer eines einzelnen und `vor`, die Id des
 * Eintrags, ab dem es älter wird.
 */
@Component({
  selector: 'app-verlauf',
  imports: [Knopf, Personenwahl, RouterLink, Seite, Verlaufsliste],
  template: `
    <app-seite [titel]="t('verlauf.titel')">
      <a aktionen app-knopf [routerLink]="dokument() ? ['/dokumente', dokument()] : '/dokumente'">{{
        dokument() ? t('verlauf.zuDokument', { nummer: dokument()! }) : t('verlauf.zuDenDokumenten')
      }}</a>

      <p>{{ t('verlauf.erklaerung') }}</p>
      @if (!dokument()) {
        <app-personenwahl [wer]="wer()" (gewaehlt)="waehle({ wer: $event })" />
      }
      <label>
        <input
          type="checkbox"
          [checked]="nurPersonen()"
          (change)="waehle({ nurPersonen: nurPersonen() ? null : true })"
        />
        <span>{{ t('verlauf.nurPersonen') }}</span>
      </label>

      <p role="status" class="neben">{{ t(meldung()) }}</p>
      @if (verlauf.error(); as fehler) {
        <p role="alert">{{ t(fehlertext(fehler)) }}</p>
      }
      @if (verlauf.hasValue()) {
        <app-verlaufsliste
          [zeilen]="verlauf.value().eintraege"
          [mitDokument]="true"
          (veraltet)="verlauf.reload()"
        />
        @if (vor() || verlauf.value().weitere) {
          <nav [attr.aria-label]="t('allgemein.teileDerListe')">
            @if (vor()) {
              <a
                app-knopf
                routerLink="."
                queryParamsHandling="merge"
                [queryParams]="{ vor: null }"
                >{{ t('verlauf.neueste') }}</a
              >
            }
            @if (verlauf.value().weitere) {
              <a
                app-knopf
                routerLink="."
                queryParamsHandling="merge"
                [queryParams]="{ vor: verlauf.value().letzter }"
                >{{ t('allgemein.aeltere') }}</a
              >
            }
          </nav>
        }
      }
    </app-seite>
  `,
  styles: `
    label {
      display: flex;
      align-items: center;
      gap: 12px;
      min-height: var(--bedienhoehe);
      cursor: pointer;
    }
    input {
      flex: none;
      width: 22px;
      height: 22px;
      margin: 0;
      accent-color: var(--farbe-haupt);
    }
    .neben {
      color: var(--farbe-nebentext);
      font-size: 0.9375rem;
    }
    .neben:empty {
      display: none;
    }
    nav {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }
  `,
})
export class Verlauf {
  protected readonly t = inject(Texte).t;
  private readonly router = inject(Router);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly nurPersonen = computed(() => this.angaben().get('nurPersonen') === 'true');
  protected readonly vor = computed(() => this.angaben().get('vor') ?? undefined);
  protected readonly dokument = computed(() => {
    const nummer = this.angaben().get('dokument') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });

  protected readonly verlauf = lies('/api/verlauf', () => ({
    suche: {
      ...(this.dokument() ? { dokument: this.dokument() } : vorfilter(this.wer())),
      nurPersonen: this.nurPersonen() || undefined,
      vor: this.vor(),
    },
  }));

  protected readonly meldung = computed((): Angabe | undefined => {
    if (!this.verlauf.hasValue()) {
      return this.verlauf.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    return this.verlauf.value().eintraege.length || this.verlauf.value().weitere
      ? undefined
      : angabe(this.vor() ? 'verlauf.keineAelteren' : 'verlauf.keine');
  });

  protected waehle(angaben: { wer?: string | null; nurPersonen?: true | null }) {
    void this.router.navigate([], {
      queryParams: { ...angaben, vor: null },
      queryParamsHandling: 'merge',
    });
  }
}
