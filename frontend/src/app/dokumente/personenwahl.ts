import { Component, computed, inject, input, output } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';
import { Texte } from '../sprache/texte';

export const ALLE = 'alle';

/** Was die API daraus macht. Ohne Wahl sind es die eigenen Dokumente. */
export function vorfilter(wer: string | undefined) {
  return wer === ALLE ? { alle: true } : { besitzer: wer };
}

/** Wessen Dokumente eine Liste zeigt: die eigenen, die einer anderen Person oder alle. */
@Component({
  selector: 'app-personenwahl',
  template: `
    <div role="group" [attr.aria-label]="t('suche.wessen')">
      <button type="button" [attr.aria-pressed]="!wer()" (click)="gewaehlt.emit(null)">
        {{ t('suche.meine') }}
      </button>
      @for (person of andere(); track person.id) {
        <button
          type="button"
          [attr.aria-pressed]="wer() === person.id"
          (click)="gewaehlt.emit(person.id)"
        >
          <bdi>{{ person.name }}</bdi>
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
  private readonly ich = inject(Anmeldung).person;
  protected readonly alle = ALLE;

  /** Id einer Person oder `alle`, sonst die eigenen. */
  readonly wer = input<string>();
  /** `null` für die eigenen. */
  readonly gewaehlt = output<string | null>();

  private readonly personen = lies('/api/personen/namen');
  protected readonly andere = computed(() =>
    this.personen.hasValue() ? this.personen.value().filter((p) => p.id !== this.ich()?.id) : [],
  );
}
