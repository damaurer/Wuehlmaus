import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Kaufkarte } from './kaufkarte';

/** Was laut den Belegen gekauft wurde, das Neueste zuerst. */
@Component({
  selector: 'app-kaeufe',
  imports: [Kaufkarte, Knopf, Personenwahl, Seite],
  template: `
    <app-seite [titel]="t('kauf.titel')">
      <p>{{ t('kauf.erklaerung') }}</p>
      <app-personenwahl fuerMich="danach" [wer]="wer()" (gewaehlt)="waehle($event)" />
      <p #gemeldet role="status" tabindex="-1">{{ t(meldung()) }}</p>
      <div role="alert">
        @if (kaeufe.error(); as grund) {
          <p class="hinweis">{{ t(fehlertext(grund)) }}</p>
        }
      </div>
      <p role="status">{{ t(stand()) }}</p>
      @if (kaeufe.hasValue()) {
        <ul>
          @for (kauf of kaeufe.value(); track kauf.beleg.nummer) {
            <li><app-kaufkarte [kauf]="kauf" (geaendert)="melde($event)" /></li>
          }
        </ul>
        @if (!kaeufe.value().length && wer() !== alle) {
          <button type="button" app-knopf (click)="waehle(alle)">
            {{ t('kauf.alleZeigen') }}
          </button>
        }
        <p class="neben">{{ t('kauf.ergaenzen') }}</p>
        <p class="neben">{{ t('kauf.gesetzlich') }}</p>
      }
    </app-seite>
  `,
  styleUrl: './ueberblick.css',
  styles: `
    li {
      padding: 20px 0;
    }
  `,
})
export class Kaeufe {
  protected readonly t = inject(Texte).t;
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly kaeufe = lies('/api/kaeufe', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));
  protected readonly stand = computed((): Angabe | undefined =>
    this.kaeufe.hasValue()
      ? angabe('kauf.stand', { anzahl: this.kaeufe.value().length })
      : this.kaeufe.isLoading()
        ? angabe('suche.wirdGeladen')
        : undefined,
  );
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');

  protected melde(meldung: Angabe) {
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich. Solange die Meldung leer ist, nimmt sie keinen an.
    afterNextRender(() => this.gemeldet()?.nativeElement.focus(), { injector: this.injector });
    this.kaeufe.reload();
  }

  protected waehle(wer: string | null) {
    this.meldung.set(undefined);
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }
}
