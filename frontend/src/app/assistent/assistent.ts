import { Component } from '@angular/core';
import { Seite } from '../bausteine/seite';

@Component({
  selector: 'app-assistent',
  imports: [Seite],
  template: `
    <app-seite titel="Assistent">
      <p>
        Dein Dokumenten-Assistent im Heimnetz. Hier wirst du Fragen zu deinen Dokumenten stellen
        können, sobald der Chat gebaut ist.
      </p>
    </app-seite>
  `,
})
export class Assistent {}
