import { Component, computed, inject, input, linkedSignal, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { type Fakt, Faktkarte } from './faktkarte';

type Feld = components['schemas']['Feldansicht'];

const GRUENDE: Record<NonNullable<Feld['grund']>, Schluessel> = {
  ENTSCHEIDUNG: 'formular.grund.entscheidung',
  UNTERSCHRIFT: 'formular.grund.unterschrift',
  UNBEKANNT: 'formular.grund.unbekannt',
  FEHLT: 'formular.grund.fehlt',
  NAME_UNKLAR: 'formular.grund.nameUnklar',
  PASST_NICHT: 'formular.grund.passtNicht',
};

/** Ein Formular, ausgefüllt mit den Angaben der Person: was drinsteht, woher es kommt und was noch fehlt. Sonst leer. */
@Component({
  selector: 'app-formular-abschnitt',
  imports: [Faktkarte, Knopf, RouterLink],
  templateUrl: './formular-abschnitt.html',
  styleUrls: ['./einordnung-abschnitt.css', './formular-abschnitt.css'],
})
export class FormularAbschnitt {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly nummer = input.required<number>();
  /** Jemand hat einen Wert geprüft. */
  readonly veraltet = output();

  /** Auch wenn es jemand anderen betrifft. */
  protected readonly trotzdem = linkedSignal<number, boolean>({
    source: this.nummer,
    computation: () => false,
  });
  protected readonly formular = lies('/api/dokumente/{nummer}/formular', () => ({
    pfad: { nummer: this.nummer() },
    suche: { trotzdem: this.trotzdem() || undefined },
  }));
  protected readonly ansicht = computed(() =>
    this.formular.hasValue() && this.formular.value().lage !== 'KEINES'
      ? this.formular.value()
      : undefined,
  );
  protected readonly zeigtFelder = computed(
    () => this.ansicht()?.lage === 'BEREIT' && (this.ansicht()!.fuerMich || this.trotzdem()),
  );
  protected readonly datei = computed(
    () =>
      `/api/dokumente/${this.nummer()}/formular/datei?ngsw-bypass${this.trotzdem() ? '&trotzdem=true' : ''}`,
  );
  /** Ein Hinweis zur Anschrift gilt für Straße und Ort, steht aber nur einmal da. */
  protected readonly gefuellte = computed(() => {
    const gezeigt = new Set<string>();
    return (this.ansicht()?.felder ?? []).flatMap(({ nr, beschriftung, wert }) => {
      if (!wert) {
        return [];
      }
      const hinweis = wert.hinweis && this.t(wert.hinweis);
      const neu = hinweis && !gezeigt.has(hinweis) ? hinweis : undefined;
      if (neu) {
        gezeigt.add(neu);
      }
      return [{ nr, beschriftung, wert, hinweis: neu }];
    });
  });
  protected readonly offene = computed(() =>
    (this.ansicht()?.felder ?? []).flatMap(({ nr, beschriftung, grund }) =>
      grund ? [{ nr, beschriftung, grund, text: GRUENDE[grund] }] : [],
    ),
  );
  /** Von einem Bild abgelesen. Eine Anschrift füllt mehrere Felder und ist nur einmal zu prüfen. */
  protected readonly ungeprueft = computed(() => {
    const fakten = new Map<string, Fakt>();
    for (const { wert } of this.gefuellte()) {
      if (wert.fakt?.pruefung === 'OFFEN') {
        fakten.set(wert.fakt.id, wert.fakt);
      }
    }
    return [...fakten.values()];
  });

  protected geprueft() {
    this.formular.reload();
    this.veraltet.emit();
  }
}
