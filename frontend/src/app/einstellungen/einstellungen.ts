import { Component, computed, inject } from '@angular/core';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Installation } from '../rahmen/installation';

@Component({
  selector: 'app-einstellungen',
  imports: [Knopf, Seite],
  templateUrl: './einstellungen.html',
  styleUrl: './einstellungen.css',
})
export class Einstellungen {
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
