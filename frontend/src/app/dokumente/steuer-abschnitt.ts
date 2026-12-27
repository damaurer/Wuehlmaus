import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Belegformular, THEMEN } from '../ueberblick/belegformular';

/** Ob das Dokument in der Steuermappe steht. Hier lässt sich auch aufnehmen, was die App nicht erkannt hat. */
@Component({
  selector: 'app-steuer-abschnitt',
  imports: [Belegformular, Knopf, RouterLink],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('steuer.abschnitt') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    @if (fehler(); as grund) {
      <p role="alert" class="hinweis">{{ t(grund) }}</p>
    }
    @if (stand.hasValue()) {
      @let wert = stand.value();
      <p>{{ t(satz()) }}</p>
      @if (drin() && wert.jahr) {
        <a routerLink="/ueberblick/steuermappe" [queryParams]="{ jahr: wert.jahr }">{{
          t('sprung.steuermappe')
        }}</a>
      }
      <div class="knoepfe">
        <button
          type="button"
          app-knopf
          [attr.aria-expanded]="offen()"
          (click)="offen.set(!offen())"
        >
          {{ drin() ? t('steuer.aendern') : t('steuer.aufnehmen') }}
        </button>
        @if (wert.zustand && wert.zustand !== 'AUSGESCHLOSSEN') {
          <button type="button" app-knopf (click)="schliesseAus()">
            {{ t('steuer.ausschliessen') }}
          </button>
        }
      </div>
      @if (offen()) {
        <app-belegformular
          [nummer]="nummer()"
          [thema]="wert.thema"
          [jahr]="wert.jahr"
          [betrag]="wert.betrag"
          (gespeichert)="gespeichert()"
        />
      }
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    .neben:empty {
      display: none;
    }
    app-belegformular {
      margin-top: 10px;
    }
  `,
})
export class SteuerAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  /** Im Verlauf steht etwas Neues. */
  readonly veraltet = output();

  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');
  protected readonly offen = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly fehler = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });

  protected readonly stand = lies('/api/dokumente/{nummer}/steuerbeleg', () => ({
    pfad: { nummer: this.nummer() },
  }));
  protected readonly drin = computed(() => {
    const zustand = this.stand.hasValue() ? this.stand.value().zustand : undefined;
    return zustand === 'AUFGENOMMEN' || zustand === 'GESAMMELT';
  });
  protected readonly satz = computed((): Angabe | undefined => {
    if (!this.stand.hasValue()) {
      return undefined;
    }
    const { zustand, thema, jahr, betrag } = this.stand.value();
    if (!zustand || !thema) {
      return angabe('steuer.zustand.keiner');
    }
    if (zustand === 'AUSGESCHLOSSEN') {
      return angabe('steuer.zustand.ausgeschlossen');
    }
    const angaben = {
      jahr: jahr ? String(jahr) : '',
      thema: this.t(THEMEN[thema]),
      betrag: betrag === undefined ? this.t('steuer.ohneBetrag') : this.texte.euro(betrag),
    };
    return this.drin()
      ? angabe('steuer.zustand.drin', angaben)
      : angabe('steuer.zustand.vorgeschlagen', angaben);
  });

  protected async schliesseAus() {
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/steuerbeleg', {
        pfad: { nummer: this.nummer() },
        inhalt: { wunsch: 'AUSSCHLIESSEN' },
      });
      this.gespeichert();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }

  protected gespeichert() {
    this.offen.set(false);
    this.meldung.set(angabe('allgemein.gespeichert'));
    this.ueberschrift().nativeElement.focus();
    this.stand.reload();
    this.veraltet.emit();
  }
}
