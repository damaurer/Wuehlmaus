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
    // Der Zugang und die Einrichtung stehen unter derselben Adresse statt der Ansicht da.
    const schritt = this.anmeldung.schritt();
    const ansicht =
      schritt === 'fertig'
        ? (this.buildTitle(zustand) as Schluessel | undefined)
        : schritt === 'einrichtung'
          ? 'einrichtung.titel'
          : 'anmeldung.anmelden';
    this.titel.setTitle(
      ansicht ? this.t('app.seitentitel', { ansicht: this.t(ansicht) }) : 'Wühlmaus',
    );
  }
}
