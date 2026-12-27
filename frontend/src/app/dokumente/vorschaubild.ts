import { Component, computed, input, linkedSignal } from '@angular/core';
import { Symbolbild } from '../bausteine/symbol';

/** Die erste Seite in klein. Nicht jedes Dokument hat ein Bild, Notizen nie, dann steht dort ein Symbol. */
@Component({
  selector: 'app-vorschaubild',
  imports: [Symbolbild],
  template: `
    @if (vorhanden() && !notiz()) {
      <img [src]="adresse()" alt="" loading="lazy" (error)="vorhanden.set(false)" />
    } @else {
      <app-symbol [name]="notiz() ? 'notiz' : 'dokumente'" />
    }
  `,
  styles: `
    :host {
      display: flex;
      align-items: center;
      justify-content: center;
      flex: none;
      width: 64px;
      height: 88px;
      overflow: hidden;
      color: var(--farbe-nebentext);
      background: var(--farbe-flaeche);
      border: 1px solid var(--farbe-linie);
    }
    img {
      width: 100%;
      height: 100%;
      object-fit: cover;
      object-position: top;
    }
  `,
})
export class Vorschaubild {
  readonly nummer = input.required<number>();
  /** Davon gibt es nie ein Bild. */
  readonly notiz = input(false);
  // Am Service Worker vorbei, wie alle Aufrufe der API
  protected readonly adresse = computed(
    () => `/api/dokumente/${this.nummer()}/vorschau?ngsw-bypass`,
  );
  protected readonly vorhanden = linkedSignal({ source: this.nummer, computation: () => true });
}
