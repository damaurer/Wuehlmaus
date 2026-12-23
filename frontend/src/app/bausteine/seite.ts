import { Component, input } from '@angular/core';

/** Grundform jeder Ansicht: Überschrift, daneben Knöpfe mit dem Attribut `aktionen`, darunter der Inhalt. */
@Component({
  selector: 'app-seite',
  template: `
    <header>
      <h1 tabindex="-1">{{ titel() }}</h1>
      <ng-content select="[aktionen]" />
    </header>
    <div class="inhalt"><ng-content /></div>
  `,
  styleUrl: './seite.css',
})
export class Seite {
  readonly titel = input.required<string>();
}
