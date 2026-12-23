import { Injectable, inject } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterStateSnapshot, TitleStrategy } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';

@Injectable()
export class Seitentitel extends TitleStrategy {
  private readonly titel = inject(Title);
  private readonly anmeldung = inject(Anmeldung);

  override updateTitle(zustand: RouterStateSnapshot) {
    // Vor der Anmeldung steht statt der Ansicht der Zugang da, unter derselben Adresse.
    const ansicht = this.anmeldung.schritt() === 'fertig' ? this.buildTitle(zustand) : 'Anmelden';
    this.titel.setTitle(ansicht ? `${ansicht} – Wühlmaus` : 'Wühlmaus');
  }
}
