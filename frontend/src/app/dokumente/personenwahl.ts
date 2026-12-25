import { Component, computed, inject, input, output } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';
import { Texte } from '../sprache/texte';

export const ALLE = 'alle';
/** Worum sich die Person kümmert, wo die Liste sonst mit den eigenen beginnt. */
export const VERANTWORTLICH = 'verantwortlich';

/** Was die API daraus macht. Was ohne Wahl gilt, hängt von der Liste ab, siehe `fuerMich`. */
export function vorfilter(wer: string | undefined) {
  return wer === ALLE ? { alle: true } : { besitzer: wer };
}

/** Dasselbe für Listen mit `fuerMich="danach"`. */
export function vorfilterMitFuerMich(wer: string | undefined) {
  return wer === VERANTWORTLICH ? { verantwortlich: true } : vorfilter(wer);
}

/**
 * Wessen Dokumente eine Liste zeigt: die eigenen, die einer anderen Person oder alle. Bei Hinweisen steht davor,
 * worum sich die Person kümmert. Manche Listen bieten das erst nach den eigenen an.
 */
@Component({
  selector: 'app-personenwahl',
  template: `
    <div role="group" [attr.aria-label]="t('suche.wessen')">
      <button
        type="button"
        [attr.aria-pressed]="!wer() || (!zuerstFuerMich() && wer() === ich()?.id)"
        (click)="gewaehlt.emit(null)"
      >
        {{ t(zuerstFuerMich() ? 'suche.fuerMich' : 'suche.meine') }}
      </button>
      @if (fuerMich() === 'danach') {
        <button
          type="button"
          [attr.aria-pressed]="wer() === verantwortlich"
          (click)="gewaehlt.emit(verantwortlich)"
        >
          {{ t('suche.fuerMich') }}
        </button>
      }
      @for (person of personenliste(); track person.id) {
        <button
          type="button"
          [attr.aria-pressed]="wer() === person.id"
          (click)="gewaehlt.emit(person.id)"
        >
          <bdi>{{ person.id === ich()?.id ? t('suche.meine') : person.name }}</bdi>
        </button>
      }
      <button type="button" [attr.aria-pressed]="wer() === alle" (click)="gewaehlt.emit(alle)">
        {{ t('suche.alle') }}
      </button>
    </div>
  `,
  styles: `
    div {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }
    button {
      min-width: 64px;
      max-width: 100%;
      min-height: var(--bedienhoehe);
      padding: 0 14px;
      color: var(--farbe-text);
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
      overflow-wrap: anywhere;
      cursor: pointer;
    }
    [aria-pressed='true'] {
      color: var(--farbe-haupt);
      background: var(--farbe-auswahl);
      border-color: var(--farbe-haupt);
      font-weight: 600;
    }
  `,
})
export class Personenwahl {
  protected readonly t = inject(Texte).t;
  protected readonly ich = inject(Anmeldung).person;
  protected readonly alle = ALLE;
  protected readonly verantwortlich = VERANTWORTLICH;

  /** Id einer Person, `alle` oder `verantwortlich`, sonst die eigenen oder mit `fuerMich` die, um die sie sich kümmert. */
  readonly wer = input<string>();
  /** `true`: Die Liste beginnt damit. `danach`: Sie beginnt mit den eigenen und bietet es zusätzlich an. */
  readonly fuerMich = input<boolean | 'danach'>(false);
  protected readonly zuerstFuerMich = computed(() => this.fuerMich() === true);
  /** `null` für den ersten Knopf. */
  readonly gewaehlt = output<string | null>();

  private readonly personen = lies('/api/personen/namen');
  /** Beginnt die Liste mit `fuerMich`, steht die Person selbst vorn, sonst ist sie schon der erste Knopf. */
  protected readonly personenliste = computed(() => {
    const ich = this.ich()?.id;
    const personen = this.personen.hasValue() ? this.personen.value() : [];
    return [
      ...personen.filter(({ id }) => this.zuerstFuerMich() && id === ich),
      ...personen.filter(({ id }) => id !== ich),
    ];
  });
}
