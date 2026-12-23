import { Injectable, inject } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterStateSnapshot, TitleStrategy } from '@angular/router';

@Injectable()
export class Seitentitel extends TitleStrategy {
  private readonly titel = inject(Title);

  override updateTitle(zustand: RouterStateSnapshot) {
    const ansicht = this.buildTitle(zustand);
    this.titel.setTitle(ansicht ? `${ansicht} – Wühlmaus` : 'Wühlmaus');
  }
}
