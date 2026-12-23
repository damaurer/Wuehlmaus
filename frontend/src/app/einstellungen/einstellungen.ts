import { Component, computed, inject } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Installation } from '../rahmen/installation';
import { MeinKonto } from './mein-konto';
import { Personen } from './personen';
import { Sprachmodell } from './sprachmodell';
import { Ziele } from './ziele';

@Component({
  selector: 'app-einstellungen',
  imports: [Knopf, MeinKonto, Personen, Seite, Sprachmodell, Ziele],
  templateUrl: './einstellungen.html',
  styleUrl: './einstellungen.css',
})
export class Einstellungen {
  protected readonly anmeldung = inject(Anmeldung);
  protected readonly installation = inject(Installation);
  protected readonly zustand = lies('/api/zustand');

  protected readonly hinweise = computed(() =>
    this.zustand.hasValue() ? this.zustand.value().hinweise : [],
  );

  protected readonly meldung = computed(() => {
    if (this.zustand.isLoading()) {
      return 'Das Backend wird geprüft …';
    }
    return this.zustand.hasValue() && this.zustand.value().bereit
      ? 'Das Backend ist bereit.'
      : 'Das Backend ist nicht bereit.';
  });
}
