import { Component, input } from '@angular/core';

/** Gestaltung für Knöpfe und Links, die wie Knöpfe aussehen: `<button type="button" app-knopf>`. */
@Component({
  selector: 'button[app-knopf], a[app-knopf]',
  template: '<ng-content />',
  styleUrl: './knopf.css',
  host: { '[class.haupt]': 'art() === "haupt"' },
})
export class Knopf {
  /** Je Ansicht gibt es höchstens einen Hauptknopf. */
  readonly art = input<'haupt' | 'neben'>('neben');
}
