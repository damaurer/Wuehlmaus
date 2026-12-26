import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { Versandliste } from './versandliste';

/** Ein Dokument per E-Mail verschicken und sehen, an wen es schon ging. Das sieht nur, wer es verschickt hat. */
@Component({
  selector: 'app-versand-abschnitt',
  imports: [Knopf, RouterLink, Versandliste],
  template: `
    @if (emails.hasValue() && emails.value().length) {
      <h2>{{ t('versand.verschickt') }}</h2>
      <app-versandliste [eintraege]="emails.value()" />
    }
    @if (sendbar()) {
      <a app-knopf routerLink="/versand/neu" [queryParams]="{ dokument: nummer() }">{{
        t('versand.dokumentSenden')
      }}</a>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 6px;
    }
    :host:empty {
      display: none;
    }
  `,
})
export class VersandAbschnitt {
  protected readonly t = inject(Texte).t;

  readonly nummer = input.required<number>();
  /** Ob es eine Datei gibt, die sich anhängen lässt. */
  readonly sendbar = input.required<boolean>();
  protected readonly emails = lies('/api/dokumente/{nummer}/versand', () => ({
    pfad: { nummer: this.nummer() },
  }));
}
