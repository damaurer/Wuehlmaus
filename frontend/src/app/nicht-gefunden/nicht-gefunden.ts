import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';

@Component({
  selector: 'app-nicht-gefunden',
  imports: [Knopf, RouterLink, Seite],
  template: `
    <app-seite [titel]="t('app.seiteNichtGefunden')">
      <p>{{ t('app.nichtsUnterDerAdresse') }}</p>
      <a app-knopf routerLink="/">{{ t('app.zumAssistenten') }}</a>
    </app-seite>
  `,
})
export class NichtGefunden {
  protected readonly t = inject(Texte).t;
}
