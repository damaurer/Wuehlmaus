import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';
import { Versandliste } from './versandliste';

/** Alle eigenen E-Mails: was noch zu bestätigen ist, was schiefging und was hinausging. */
@Component({
  selector: 'app-postausgang',
  imports: [Knopf, RouterLink, Seite, Versandliste],
  template: `
    <app-seite [titel]="t('versand.titel')">
      <a aktionen app-knopf routerLink="/quellen">{{ t('versand.zuQuellen') }}</a>
      <p>{{ t('versand.erklaerung') }}</p>
      <div role="alert">
        @if (emails.error()) {
          <p>{{ t('versand.nichtGeladen') }}</p>
        }
      </div>
      @if (emails.hasValue()) {
        @if (emails.value().length) {
          <app-versandliste [eintraege]="emails.value()" />
        } @else {
          <p>{{ t('versand.leer') }}</p>
        }
      }
    </app-seite>
  `,
})
export class Postausgang {
  protected readonly t = inject(Texte).t;
  protected readonly emails = lies('/api/versand');
}
