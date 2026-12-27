import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  linkedSignal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { NOTFALLTHEMEN, type Notfallthema } from '../ueberblick/notfallthemen';

type Wunsch = 'AUFNEHMEN' | 'AUSSCHLIESSEN';

/** Ob das Dokument in der eigenen Notfallmappe steht. Hier lässt sich auch aufnehmen, was die App nicht erkannt hat. */
@Component({
  selector: 'app-notfall-abschnitt',
  imports: [Knopf, RouterLink],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('notfall.titel') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    @if (fehler(); as grund) {
      <p role="alert" class="hinweis">{{ t(grund) }}</p>
    }
    @if (stand.hasValue()) {
      @let wert = stand.value();
      <p>
        {{ t(satz()) }}
        @if (drin() && wert.kopie) {
          {{ t('notfall.zustand.mitKopie') }}
        }
      </p>
      @if (!wert.eingerichtet || drin()) {
        <a routerLink="/ueberblick/notfallmappe">{{ t('sprung.notfallmappe') }}</a>
      }
      @if (wert.eingerichtet && wert.erlaubt) {
        @if (!drin()) {
          <label [for]="'notfall-thema-' + nummer()">{{ t('notfall.thema') }}</label>
          <select #thema [id]="'notfall-thema-' + nummer()">
            @for (eines of themen; track eines[0]) {
              <option [value]="eines[0]" [selected]="eines[0] === (wert.thema ?? 'WICHTIGES')">
                {{ t(eines[1]) }}
              </option>
            }
          </select>
          <button type="button" app-knopf (click)="entscheide('AUFNEHMEN', thema.value)">
            {{ wert.beschraenkt ? t('notfall.trotzdem') : t('notfall.aufnehmen') }}
          </button>
        }
        @if (wert.zustand && wert.zustand !== 'AUSGESCHLOSSEN') {
          <button type="button" app-knopf (click)="entscheide('AUSSCHLIESSEN')">
            {{ t('notfall.ausschliessen') }}
          </button>
        }
      }
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    :host {
      align-items: flex-start;
    }
    .neben:empty {
      display: none;
    }
    label {
      font-weight: 500;
    }
    select {
      max-width: 100%;
      min-height: var(--bedienhoehe);
      padding: 0 12px;
      color: inherit;
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
    }
  `,
})
export class NotfallAbschnitt {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();

  protected readonly themen = Object.entries(NOTFALLTHEMEN);
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly fehler = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });

  protected readonly stand = lies('/api/dokumente/{nummer}/notfallmappe', () => ({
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
    const { eingerichtet, erlaubt, zustand, thema } = this.stand.value();
    if (!eingerichtet) {
      return angabe('notfall.zustand.nichtEingerichtet');
    }
    if (!erlaubt) {
      return angabe('notfall.zustand.fremd');
    }
    const unter = { thema: thema ? this.t(NOTFALLTHEMEN[thema]) : '' };
    switch (zustand) {
      case 'AUFGENOMMEN':
      case 'GESAMMELT':
        return angabe('notfall.zustand.drin', unter);
      case 'VORGESCHLAGEN':
        return angabe('notfall.zustand.vorgeschlagen', unter);
      case 'ZURUECKGEHALTEN':
        return angabe('notfall.zustand.zurueckgehalten');
      case 'AUSGESCHLOSSEN':
        return angabe('notfall.zustand.ausgeschlossen');
      case undefined:
        return angabe('notfall.zustand.keiner');
    }
  });

  protected async entscheide(wunsch: Wunsch, thema?: string) {
    this.fehler.set(undefined);
    const beschraenktes =
      wunsch === 'AUFNEHMEN' && this.stand.hasValue() && this.stand.value().beschraenkt;
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/notfallmappe', {
        pfad: { nummer: this.nummer() },
        inhalt: { wunsch, thema: thema as Notfallthema | undefined, kopie: false, beschraenktes },
      });
      this.meldung.set(angabe('allgemein.gespeichert'));
      this.ueberschrift().nativeElement.focus();
      this.stand.reload();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
