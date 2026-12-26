import { Component, inject, input, output } from '@angular/core';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

type Empfaengervorschlag = components['schemas']['Empfaengervorschlag'];

/** Eine Adresse, vor der die Wühlmaus warnt, setzt nur die Person selbst ein. */
export function sichereAdresse([erster]: readonly Empfaengervorschlag[]) {
  return erster && !erster.warnung ? erster.adresse : '';
}

/** An wen ein Formular oder Schreiben gehen könnte, und woher die Adresse stammt. */
@Component({
  selector: 'app-empfaengerliste',
  imports: [Knopf],
  template: `
    <section aria-labelledby="empfaenger">
      <h2 id="empfaenger">{{ t('formular.senden.vorgeschlagen') }}</h2>
      @if (vorschlaege().length) {
        <ul>
          @for (einer of vorschlaege(); track einer.adresse) {
            <li>
              <strong
                ><bdi>{{ einer.adresse }}</bdi></strong
              >
              @for (herkunft of einer.herkunft; track $index) {
                <p class="neben">{{ t(herkunft) }}</p>
              }
              @if (einer.warnung) {
                <p class="hinweis">{{ t(einer.warnung) }}</p>
              }
              <button
                type="button"
                app-knopf
                [attr.aria-label]="t('formular.senden.nimm', { adresse: einer.adresse })"
                (click)="gewaehlt.emit(einer.adresse)"
              >
                {{ t('formular.senden.uebernehmen') }}
              </button>
            </li>
          }
        </ul>
      } @else {
        <p>{{ ohne() }}</p>
      }
    </section>
  `,
  styleUrl: './empfaengerliste.css',
})
export class Empfaengerliste {
  protected readonly t = inject(Texte).t;

  readonly vorschlaege = input.required<readonly Empfaengervorschlag[]>();
  /** Steht da, wenn es keine gibt. */
  readonly ohne = input.required<string>();
  readonly gewaehlt = output<string>();
}
