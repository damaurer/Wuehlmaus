import { Component, computed, inject } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { SCHRITTNAMEN } from './schritte';

/** Was von der Einrichtung noch offen ist, in den Einstellungen und nur für den Verwalter. */
@Component({
  selector: 'app-offene-punkte',
  imports: [Knopf],
  template: `
    <h2>{{ t('einrichtung.titel') }}</h2>
    @if (stand.hasValue()) {
      @if (offen().length) {
        <p>{{ t('einrichtung.offenePunkte') }}</p>
        <ul class="liste" [attr.aria-label]="t('einrichtung.offenePunkte')">
          @for (schritt of offen(); track schritt.art) {
            <li>{{ t(namen[schritt.art]) }}</li>
          }
        </ul>
      } @else {
        <p>{{ t('einrichtung.allesErledigt') }}</p>
      }
    }
    <button type="button" app-knopf (click)="anmeldung.oeffneEinrichtung()">
      {{ t(offen().length ? 'einrichtung.fortsetzen' : 'einrichtung.oeffnen') }}
    </button>
  `,
  styleUrl: '../einstellungen/abschnitt.css',
})
export class OffenePunkte {
  protected readonly t = inject(Texte).t;
  protected readonly anmeldung = inject(Anmeldung);
  protected readonly stand = lies('/api/einrichtung');
  protected readonly namen = SCHRITTNAMEN;
  protected readonly offen = computed(() =>
    this.stand.hasValue() ? this.stand.value().schritte.filter(({ erledigt }) => !erledigt) : [],
  );

  /** Nach einer Änderung an anderer Stelle der Seite. */
  aktualisiere() {
    this.stand.reload();
  }
}
