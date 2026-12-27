import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { Texte } from '../sprache/texte';

let anzahl = 0;

/** Beschriftetes Eingabefeld für `app-formular`. Passwörter lassen sich zum Prüfen anzeigen. */
@Component({
  selector: 'app-eingabe',
  template: `
    <label [for]="id">{{ titel() }}</label>
    <div class="zeile">
      <input
        #eingabefeld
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
        [attr.min]="zahl() ? 0 : null"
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
          [attr.aria-label]="
            t(sichtbar() ? 'konto.passwortVerbergen' : 'konto.passwortAnzeigen', { feld: titel() })
          "
          (click)="sichtbar.set(!sichtbar())"
        >
          {{ t(sichtbar() ? 'allgemein.verbergen' : 'allgemein.anzeigen') }}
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
  protected readonly t = inject(Texte).t;

  readonly titel = input.required<string>();
  /** Unter diesem Namen bekommt `app-formular` den Wert. */
  readonly feld = input.required<string>();
  readonly passwort = input(false);
  /** Ein Tag mit dem Kalender des Geräts, der Wert ist `2026-12-31`. */
  readonly datum = input(false);
  /** Der Wert ist `18:00`. */
  readonly uhrzeit = input(false);
  /** Eine ganze Zahl ab 0. */
  readonly zahl = input(false);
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

  private readonly eingabefeld = viewChild.required<ElementRef<HTMLInputElement>>('eingabefeld');
  protected readonly id = `eingabe-${++anzahl}`;
  protected readonly sichtbar = signal(false);
  protected readonly art = computed(() =>
    this.datum()
      ? 'date'
      : this.uhrzeit()
        ? 'time'
        : this.zahl()
          ? 'number'
          : this.passwort() && !this.sichtbar()
            ? 'password'
            : 'text',
  );

  /** Ersetzt auch, was die Person schon getippt hat. */
  setze(wert: string) {
    const feld = this.eingabefeld().nativeElement;
    feld.value = wert;
    feld.focus();
  }
}
