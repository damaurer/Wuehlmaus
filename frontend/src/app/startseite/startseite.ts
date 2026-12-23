import { Component, computed } from '@angular/core';
import { lies } from '../api/api';

@Component({
  selector: 'app-startseite',
  templateUrl: './startseite.html',
})
export class Startseite {
  protected readonly zustand = lies('/api/zustand');

  protected readonly meldung = computed(() => {
    if (this.zustand.isLoading()) {
      return 'Das Backend wird geprüft …';
    }
    return this.zustand.hasValue() && this.zustand.value().bereit
      ? 'Das Backend ist bereit.'
      : 'Das Backend ist nicht bereit.';
  });
}
