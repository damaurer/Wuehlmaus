import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, input, output, signal } from '@angular/core';
import { Aenderung, lies } from '../api/api';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Titel und Kategorie eines Dokuments von Hand angeben, etwa weil sich sein Inhalt nicht lesen lässt. */
@Component({
  selector: 'app-angaben-formular',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="speichere" (input)="neueKategorie.set(undefined)">
      <app-eingabe [titel]="t('dokument.titel')" feld="titel" [hoechstens]="200" [wert]="titel()" />
      @if (mitKategorie()) {
        <app-eingabe
          [titel]="t('dokument.kategorie')"
          feld="kategorie"
          [pflicht]="false"
          [hoechstens]="60"
          [wert]="kategorie()"
          [vorschlaege]="kategorien.hasValue() ? kategorien.value() : []"
          [hilfe]="t('dokument.kategorieHilfe')"
        />
      }
      <button type="submit" app-knopf>
        {{ t(neueKategorie() === undefined ? 'allgemein.speichern' : 'dokument.neueKategorie') }}
      </button>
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
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  readonly titel = input.required<string>();
  readonly kategorie = input('');
  /** Liegt es schon in einem Ordner, gehört die Kategorie zu dem und ändert sich mit ihm. */
  readonly mitKategorie = input(true);
  /** Meldet den neuen Titel. */
  readonly gespeichert = output<string>();

  protected readonly kategorien = lies('/api/kategorien');

  /** Diese kennt die Wühlmaus noch nicht. Der nächste Tipp auf den Knopf legt sie an. */
  protected readonly neueKategorie = signal<string | undefined>(undefined);

  protected readonly speichere = async ({ titel, kategorie }: Record<string, string>) => {
    const neueKategorie = !!kategorie && kategorie === this.neueKategorie();
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/angaben', {
        pfad: { nummer: this.nummer() },
        inhalt: { titel, kategorie, neueKategorie },
      });
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 409) {
        this.neueKategorie.set(kategorie);
      }
      throw fehler;
    }
    this.gespeichert.emit(titel.trim());
  };
}
