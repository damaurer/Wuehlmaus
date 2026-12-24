import { Injectable, inject } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterStateSnapshot, TitleStrategy } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Texte } from '../sprache/texte';

/** Als `title` steht in den Routen ein Schlüssel. */
@Injectable()
export class Seitentitel extends TitleStrategy {
  private readonly titel = inject(Title);
  private readonly anmeldung = inject(Anmeldung);
  private readonly t = inject(Texte).t;

  override updateTitle(zustand: RouterStateSnapshot) {
    // Vor der Anmeldung steht statt der Ansicht der Zugang da, unter derselben Adresse.
    const ansicht =
      this.anmeldung.schritt() === 'fertig'
        ? (this.buildTitle(zustand) as Schluessel | undefined)
        : 'anmeldung.anmelden';
    this.titel.setTitle(
      ansicht ? this.t('app.seitentitel', { ansicht: this.t(ansicht) }) : 'Wühlmaus',
    );
  }
}
