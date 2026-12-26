import { Component, computed, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { Fassungsliste } from './fassungsliste';

/** Sagt am Dokument, wie weit das Formular ist, und führt dorthin, wo es sich prüfen lässt. Sonst leer. */
@Component({
  selector: 'app-formular-abschnitt',
  imports: [Fassungsliste, Knopf, RouterLink],
  templateUrl: './formular-abschnitt.html',
  styleUrls: ['./einordnung-abschnitt.css', './formular-abschnitt.css'],
})
export class FormularAbschnitt {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly nummer = input.required<number>();
  /** Eine Fassung ist gelöscht, am Dokument stehen ihre Dateien. */
  readonly veraltet = output();

  protected readonly formular = lies('/api/dokumente/{nummer}/formular', () => ({
    pfad: { nummer: this.nummer() },
  }));
  protected readonly ansicht = computed(() =>
    this.formular.hasValue() && this.formular.value().lage !== 'KEINES'
      ? this.formular.value()
      : undefined,
  );
  /** Was schon im Original stand, zählt nicht. */
  protected readonly gefuellte = computed(
    () =>
      (this.ansicht()?.felder ?? []).filter(({ wert }) => wert && wert.quelle !== 'ORIGINAL')
        .length,
  );

  protected ladeNeu() {
    this.formular.reload();
    this.veraltet.emit();
  }
}
