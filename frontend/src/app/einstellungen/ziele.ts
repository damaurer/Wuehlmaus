import { Component, inject } from '@angular/core';
import { lies } from '../api/api';
import { Texte } from '../sprache/texte';

/** Wohin Daten das Heimnetz verlassen, nur für den Verwalter. */
@Component({
  selector: 'app-ziele',
  templateUrl: './ziele.html',
  styleUrl: './abschnitt.css',
})
export class Ziele {
  protected readonly t = inject(Texte).t;
  protected readonly ziele = lies('/api/ziele/ausserhalb');

  /** Nach jeder Änderung an einem Ziel, die an anderer Stelle der Seite geschieht. */
  aktualisiere() {
    this.ziele.reload();
  }
}
