import { Component, computed, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Texte } from '../sprache/texte';

type Widerspruch = components['schemas']['Widerspruch'];

/** Nur diese vergleicht das Backend. */
const FELDER: Partial<Record<Widerspruch['feld'], Schluessel>> = {
  RECHNUNGSNUMMER: 'erechnung.feld.rechnungsnummer',
  RECHNUNGSDATUM: 'erechnung.feld.rechnungsdatum',
  RECHNUNGSBETRAG: 'erechnung.feld.rechnungsbetrag',
  ZAHLBETRAG: 'erechnung.feld.zahlbetrag',
  FAELLIG: 'erechnung.feld.faellig',
  ABBUCHUNG: 'erechnung.feld.abbuchung',
  IBAN: 'fakt.art.iban',
  IBAN_ABBUCHUNG: 'fakt.art.iban',
};

/** Wo die Daten einer E-Rechnung zu sehen sind, und was auf ihren übrigen Seiten anders dasteht. */
@Component({
  selector: 'app-rechnungsabgleich',
  imports: [RouterLink],
  template: `
    @if (widersprueche().length) {
      <div class="hinweis">
        <h2>{{ t('erechnung.widerspruch.titel') }}</h2>
        <p>{{ t('erechnung.widerspruch.erklaerung') }}</p>
        <ul>
          @for (eintrag of widersprueche(); track eintrag.feld) {
            <li>
              <h3>{{ t(eintrag.name) }}</h3>
              <p>
                {{ t('erechnung.inDenDaten') }}
                <a
                  [routerLink]="['/dokumente', nummer()]"
                  [queryParams]="stelle(eintrag)"
                  (click)="gezeigt.emit()"
                  ><bdi>{{ eintrag.inDaten }}</bdi></a
                >
              </p>
              <p>
                @if (eintrag.aufSeite; as sichtbar) {
                  {{ t('erechnung.aufSeite', { seite: sichtbar.seite }) }}
                  <a
                    [routerLink]="['/dokumente', nummer()]"
                    [queryParams]="stelle(sichtbar)"
                    (click)="gezeigt.emit()"
                    ><bdi>{{ sichtbar.wert }}</bdi></a
                  >
                } @else {
                  {{ t('erechnung.nichtZuSehen') }}
                }
              </p>
            </li>
          }
        </ul>
      </div>
    }
    <!-- Bei einer reinen XML-Datei sind die Daten schon das Erste, was zu sehen ist. -->
    @if (seite() > 1) {
      <p class="neben">
        {{ t('erechnung.enthaeltDaten') }}
        <a [routerLink]="['/dokumente', nummer()]" [queryParams]="{ seite: seite() }">{{
          t('fakt.zeige', { seite: seite() })
        }}</a>
      </p>
    }
  `,
  styleUrl: './rechnungsabgleich.css',
})
export class Rechnungsabgleich {
  protected readonly t = inject(Texte).t;

  readonly nummer = input.required<number>();
  /** Dort stehen die Daten. */
  readonly seite = input.required<number>();
  /** Eine Stelle ist gewählt, vielleicht dieselbe wie zuvor. */
  readonly gezeigt = output();

  private readonly vergleich = lies('/api/dokumente/{nummer}/widersprueche', () => ({
    pfad: { nummer: this.nummer() },
  }));
  protected readonly widersprueche = computed(() =>
    (this.vergleich.hasValue() ? this.vergleich.value() : []).map((eintrag) => ({
      ...eintrag,
      name: FELDER[eintrag.feld] ?? ('fakt.art.sonstiges' as const),
    })),
  );

  protected stelle({ seite, anfang, ende }: Pick<Widerspruch, 'seite' | 'anfang' | 'ende'>) {
    return { seite, stelle: `${anfang}-${ende}` };
  }
}
