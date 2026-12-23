import { httpResource } from '@angular/common/http';
import { Component, computed } from '@angular/core';

@Component({
  selector: 'app-startseite',
  templateUrl: './startseite.html',
})
export class Startseite {
  protected readonly zustand = httpResource<{ status: string }>(() => '/api/zustand');

  protected readonly meldung = computed(() => {
    if (this.zustand.isLoading()) {
      return 'Das Backend wird geprüft …';
    }
    return this.zustand.hasValue() && this.zustand.value().status === 'UP'
      ? 'Das Backend ist bereit.'
      : 'Das Backend ist nicht bereit.';
  });
}
