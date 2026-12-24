import { Component, computed, input, signal } from '@angular/core';

let anzahl = 0;

/** Beschriftetes Eingabefeld für `app-formular`. Passwörter lassen sich zum Prüfen anzeigen. */
@Component({
  selector: 'app-eingabe',
  template: `
    <label [for]="id">{{ titel() }}</label>
    <div class="zeile">
      <input
        [id]="id"
        [name]="feld()"
        [type]="art()"
        [attr.autocomplete]="autocomplete()"
        [attr.minlength]="mindestens() || null"
        [attr.maxlength]="hoechstens() || (passwort() ? 200 : 100)"
        [attr.value]="wert() || null"
        [attr.aria-describedby]="hilfe() ? id + '-hilfe' : null"
        [attr.autocapitalize]="
          passwort() || technisch() || feld() === 'anmeldename' ? 'none' : null
        "
        [attr.spellcheck]="false"
        [attr.list]="vorschlaege().length ? id + '-vorschlaege' : null"
        [required]="pflicht()"
      />
      @if (vorschlaege().length) {
        <datalist [id]="id + '-vorschlaege'">
          @for (vorschlag of vorschlaege(); track vorschlag) {
            <option [value]="vorschlag"></option>
          }
        </datalist>
      }
      @if (passwort()) {
        <button
          type="button"
          [attr.aria-label]="titel() + (sichtbar() ? ' verbergen' : ' anzeigen')"
          (click)="sichtbar.set(!sichtbar())"
        >
          {{ sichtbar() ? 'Verbergen' : 'Anzeigen' }}
        </button>
      }
    </div>
    @if (hilfe()) {
      <p [id]="id + '-hilfe'">{{ hilfe() }}</p>
    }
  `,
  styleUrl: './eingabe.css',
})
export class Eingabe {
  readonly titel = input.required<string>();
  /** Unter diesem Namen bekommt `app-formular` den Wert. */
  readonly feld = input.required<string>();
  readonly passwort = input(false);
  /** Sagt dem Passwortmanager, was hier hineingehört. */
  readonly autocomplete = input('off');
  readonly mindestens = input(0);
  readonly hoechstens = input(0);
  readonly pflicht = input(true);
  /** Steht zu Beginn im Feld. */
  readonly wert = input('');
  /** Adressen und Ähnliches: Das Handy soll nichts großschreiben. */
  readonly technisch = input(false);
  readonly hilfe = input('');
  /** Bietet der Browser beim Tippen an. Etwas anderes geht auch. */
  readonly vorschlaege = input<readonly string[]>([]);

  protected readonly id = `eingabe-${++anzahl}`;
  protected readonly sichtbar = signal(false);
  protected readonly art = computed(() =>
    this.passwort() && !this.sichtbar() ? 'password' : 'text',
  );
}
