import { Component, computed, inject, input } from '@angular/core';
import { Texte } from '../sprache/texte';
import type { Feld } from './formular-feld';
import { feldname } from './formular-feldname';

/** Was in welches Feld gehört, für alle, die das Papier lieber selbst mit dem Stift ausfüllen. */
@Component({
  selector: 'app-formular-abschreibliste',
  template: `
    @if (volle().length) {
      <p>{{ t('formular.abschreiben.text') }}</p>
      <table>
        <thead>
          <tr>
            <th scope="col">{{ t('formular.abschreiben.feld') }}</th>
            <th scope="col">{{ t('formular.abschreiben.wert') }}</th>
          </tr>
        </thead>
        <tbody>
          @for (feld of volle(); track feld.nr) {
            <tr>
              <th scope="row">
                <bdi>{{ name(feld) }}</bdi>
              </th>
              <td>
                @if (feld.art === 'ANKREUZEN') {
                  {{ t('formular.angekreuzt') }}
                } @else {
                  <bdi>{{ feld.wert!.wert }}</bdi>
                }
                @if (feld.wert!.pruefen) {
                  <span class="zeichen">{{ t('formular.pruefen') }}</span>
                }
              </td>
            </tr>
          }
        </tbody>
      </table>
    } @else {
      <p>{{ t('formular.abschreiben.nichts') }}</p>
    }
    @if (offene().length) {
      <p class="neben">
        {{ t('formular.abschreiben.offen', { felder: texte.aufzaehlung(offene()) }) }}
      </p>
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 10px 12px 10px 0;
      text-align: start;
      vertical-align: top;
      border-bottom: 1px solid var(--farbe-linie);
    }
    th {
      width: 45%;
      font-weight: 500;
    }
    thead th {
      color: var(--farbe-nebentext);
      font-size: 0.875rem;
    }
    td {
      font-size: 1.125rem;
      font-weight: 600;
      white-space: pre-wrap;
    }
    .zeichen {
      display: inline-block;
      padding: 1px 8px;
      color: var(--farbe-warnung);
      background: var(--farbe-warnung-flaeche);
      border-radius: var(--rundung);
      font-size: 0.875rem;
      font-weight: 500;
    }
  `,
})
export class FormularAbschreibliste {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly felder = input.required<readonly Feld[]>();

  protected readonly name = (feld: Feld) => feldname(feld, this.t);
  /** Was schon auf dem Papier steht, muss niemand abschreiben. Unterschreiben bleibt mit dem Stift immer zu tun. */
  protected readonly volle = computed(() =>
    this.felder().filter(
      ({ art, wert }) => wert && wert.quelle !== 'ORIGINAL' && art !== 'UNTERSCHRIFT',
    ),
  );
  protected readonly offene = computed(() =>
    this.felder()
      .filter(({ art, wert }) => !wert || art === 'UNTERSCHRIFT')
      .map(this.name),
  );
}
