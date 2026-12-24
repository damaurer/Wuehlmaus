import { Component, inject, input, output } from '@angular/core';
import { Aenderung, lies } from '../api/api';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';

/** Titel und Kategorie eines Dokuments von Hand angeben, etwa weil sich sein Inhalt nicht lesen lässt. */
@Component({
  selector: 'app-angaben-formular',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <app-eingabe titel="Titel" feld="titel" [hoechstens]="200" [wert]="titel()" />
      <app-eingabe
        titel="Kategorie"
        feld="kategorie"
        [pflicht]="false"
        [hoechstens]="60"
        [wert]="kategorie()"
        [vorschlaege]="kategorien.hasValue() ? kategorien.value() : []"
        hilfe="Wähle eine vorhandene oder schreib eine neue. Du kannst das Feld auch leer lassen."
      />
      <button type="submit" app-knopf>Speichern</button>
    </form>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
  `,
})
export class AngabenFormular {
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  readonly titel = input.required<string>();
  readonly kategorie = input('');
  /** Meldet den neuen Titel. */
  readonly gespeichert = output<string>();

  protected readonly kategorien = lies('/api/kategorien');

  protected readonly speichere = async ({ titel, kategorie }: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/angaben', {
      pfad: { nummer: this.nummer() },
      inhalt: { titel, kategorie },
    });
    this.gespeichert.emit(titel.trim());
  };
}
