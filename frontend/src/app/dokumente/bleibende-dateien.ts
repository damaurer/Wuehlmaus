import { Component, inject, input } from '@angular/core';
import { Texte } from '../sprache/texte';

/** Nennt die Dateien, die die Wühlmaus beim Löschen nicht anfasst. Ohne solche bleibt es leer. */
@Component({
  selector: 'app-bleibende-dateien',
  template: `
    @if (pfade().length) {
      <p>{{ t('papierkorb.bleibt', { anzahl: pfade().length }) }}</p>
      <ul>
        @for (pfad of pfade(); track pfad) {
          <li>
            <bdi>{{ pfad }}</bdi>
          </li>
        }
      </ul>
    }
  `,
  styles: `
    :host {
      overflow-wrap: anywhere;
    }
    ul {
      margin: 4px 0 0;
      padding-inline-start: 1.25rem;
    }
  `,
})
export class BleibendeDateien {
  protected readonly t = inject(Texte).t;

  readonly pfade = input.required<readonly string[]>();
}
