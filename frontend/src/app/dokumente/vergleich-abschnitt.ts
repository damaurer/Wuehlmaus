import { Component, inject, input } from '@angular/core';
import { lies } from '../api/api';
import { Texte } from '../sprache/texte';
import { Abrechnungsvergleich } from '../ueberblick/abrechnungsvergleich';
import { Preiserhoehung } from '../ueberblick/preiserhoehung';

/** Was sich gegenüber dem Vorgänger geändert hat. Gibt es keinen, bleibt der Abschnitt leer. */
@Component({
  selector: 'app-vergleich-abschnitt',
  imports: [Abrechnungsvergleich, Preiserhoehung],
  template: `
    @if (stand.hasValue()) {
      @let gefunden = stand.value();
      @if (gefunden.abrechnung || gefunden.preis) {
        <section>
          <h2>{{ t('vergleich.titel') }}</h2>
          @if (gefunden.preis; as preis) {
            <app-preiserhoehung [preis]="preis" />
          }
          @if (gefunden.abrechnung; as vergleich) {
            <app-abrechnungsvergleich [vergleich]="vergleich" />
          }
        </section>
      }
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    section {
      display: flex;
      flex-direction: column;
      gap: 10px;
      container: vergleich / inline-size;
    }
  `,
})
export class VergleichAbschnitt {
  protected readonly t = inject(Texte).t;

  readonly nummer = input.required<number>();

  protected readonly stand = lies('/api/dokumente/{nummer}/vergleich', () => ({
    pfad: { nummer: this.nummer() },
  }));
}
