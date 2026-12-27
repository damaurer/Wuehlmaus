import { Component, computed, inject, input, output, signal } from '@angular/core';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import type { Anhang } from './versandfelder';

/** Mehr hilft hier nicht, dann sucht die Person besser genauer. */
const HOECHSTENS = 5;

/** Findet Dokumente im Archiv zum Anhängen, nur solche, die die Person sehen darf. */
@Component({
  selector: 'app-anhangsuche',
  imports: [Knopf],
  template: `
    <label for="anhangsuche">{{ t('versand.anhang.suchen') }}</label>
    <div class="zeile">
      <!-- Ohne Namen gehört das Feld nicht zur E-Mail. Enter sucht, statt sie abzuschicken. -->
      <input
        #feld
        id="anhangsuche"
        type="search"
        autocomplete="off"
        maxlength="200"
        aria-describedby="anhangsuche-hilfe"
        (keydown.enter)="$event.preventDefault(); suche(feld.value)"
      />
      <button
        type="button"
        app-knopf
        [attr.aria-busy]="treffer.isLoading()"
        (click)="suche(feld.value)"
      >
        {{ t('versand.anhang.suchen.knopf') }}
      </button>
    </div>
    <p id="anhangsuche-hilfe" class="neben">{{ t('versand.anhang.suchen.hilfe') }}</p>
    <div role="status">
      @if (treffer.error()) {
        <p>{{ t('versand.anhang.suchen.gescheitert') }}</p>
      } @else if (treffer.hasValue() && !vorschlaege().length) {
        <p>{{ t('versand.anhang.suchen.leer') }}</p>
      }
    </div>
    @if (vorschlaege().length) {
      <ul>
        @for (einer of vorschlaege(); track einer.dokument) {
          <li>
            <button type="button" app-knopf (click)="gewaehlt.emit(einer)">
              {{ t('versand.anhang.dazu', { titel: einer.name }) }}
            </button>
          </li>
        }
      </ul>
    }
  `,
  styleUrl: './anhangsuche.css',
})
export class Anhangsuche {
  protected readonly t = inject(Texte).t;

  /** Hängen schon an und fehlen deshalb in den Vorschlägen. */
  readonly vorhandene = input.required<readonly Anhang[]>();
  readonly gewaehlt = output<Anhang>();

  private readonly frage = signal('');
  protected readonly treffer = lies('/api/suche', () => {
    const frage = this.frage();
    return frage ? { suche: { frage, alle: true } } : undefined;
  });
  protected readonly vorschlaege = computed((): readonly Anhang[] => {
    const vorhandene = new Set(this.vorhandene().map(({ dokument }) => dokument));
    return this.treffer.hasValue()
      ? this.treffer
          .value()
          .treffer.filter(({ dokument }) => dokument.pfad && !vorhandene.has(dokument.nummer))
          .slice(0, HOECHSTENS)
          .map(({ dokument }) => ({ dokument: dokument.nummer, name: dokument.titel }))
      : [];
  });

  protected suche(eingabe: string) {
    this.frage.set(eingabe.trim());
  }
}
