import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';

@Component({
  selector: 'app-nicht-gefunden',
  imports: [Knopf, RouterLink, Seite],
  template: `
    <app-seite titel="Seite nicht gefunden">
      <p>Unter dieser Adresse gibt es nichts.</p>
      <a app-knopf routerLink="/">Zum Assistenten</a>
    </app-seite>
  `,
})
export class NichtGefunden {}
