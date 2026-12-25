import { Component, computed, inject, input, output } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';
import { Texte } from '../sprache/texte';

export const ALLE = 'alle';

/** Was die API daraus macht. Was ohne Wahl gilt, hängt von der Liste ab, siehe `fuerMich`. */
export function vorfilter(wer: string | undefined) {
  return wer === ALLE ? { alle: true } : { besitzer: wer };
}

/**
 * Wessen Dokumente eine Liste zeigt: die eigenen, die einer anderen Person oder alle. Bei Hinweisen steht davor,
 * worum sich die Person kümmert.
 */
@Component({
  selector: 'app-personenwahl',
  template: `
    <div role="group" [attr.aria-label]="t('suche.wessen')">
      <button
        type="button"
        [attr.aria-pressed]="!wer() || (!fuerMich() && wer() === ich()?.id)"
        (click)="gewaehlt.emit(null)"
      >
        {{ t(fuerMich() ? 'suche.fuerMich' : 'suche.meine') }}
      </button>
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

  /** Id einer Person oder `alle`, sonst die eigenen oder mit `fuerMich` die, um die sie sich kümmert. */
  readonly wer = input<string>();
  readonly fuerMich = input(false);
  /** `null` für den ersten Knopf. */
  readonly gewaehlt = output<string | null>();

  private readonly personen = lies('/api/personen/namen');
  /** Mit `fuerMich` steht die Person selbst vorn, sonst ist sie schon der erste Knopf. */
  protected readonly personenliste = computed(() => {
    const ich = this.ich()?.id;
    const personen = this.personen.hasValue() ? this.personen.value() : [];
    return [
      ...personen.filter(({ id }) => this.fuerMich() && id === ich),
      ...personen.filter(({ id }) => id !== ich),
    ];
  });
}
