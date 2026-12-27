import { Component, inject, input } from '@angular/core';
import { Texte } from '../sprache/texte';

let anzahl = 0;

/** Das mehrzeilige Feld `text` einer Notiz, für `app-formular`. */
@Component({
  selector: 'app-notizfeld',
  template: `
    <label [for]="id">{{ t('notiz.text') }}</label>
    <textarea
      [id]="id"
      name="text"
      rows="5"
      required
      maxlength="4000"
      dir="auto"
      [attr.aria-describedby]="id + '-hilfe'"
      [value]="wert()"
    ></textarea>
    <p [id]="id + '-hilfe'">{{ t('notiz.keinePasswoerter') }}</p>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 4px;
      width: 100%;
    }
    label {
      font-weight: 500;
    }
    textarea {
      width: 100%;
      padding: 10px 12px;
      color: inherit;
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
      resize: vertical;
    }
    p {
      color: var(--farbe-nebentext);
      font-size: 0.875rem;
    }
  `,
})
export class Notizfeld {
  protected readonly t = inject(Texte).t;

  /** Steht zu Beginn im Feld. */
  readonly wert = input('');

  protected readonly id = `notizfeld-${++anzahl}`;
}
