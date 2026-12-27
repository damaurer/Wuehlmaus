import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { EtikettLeser } from './etikett-leser';
import { zurAuswahl } from './orte';

/** Einen Ablageort aus der Liste oder mit seinem Etikett wählen. Im Formular heißt das Feld `ort`. */
@Component({
  selector: 'app-ortswahl',
  imports: [EtikettLeser, Knopf, RouterLink],
  template: `
    @if (orte.error(); as grund) {
      <p role="alert">{{ t(fehlertext(grund)) }}</p>
    }
    @if (orte.hasValue()) {
      @if (zurWahl().length) {
        <label for="ortswahl">{{ titel() }}</label>
        <select #auswahl id="ortswahl" name="ort" required>
          <option value="">{{ t('original.ortWaehlen') }}</option>
          @for (ort of zurWahl(); track ort.id) {
            <option [value]="ort.id" [selected]="ort.id === bisher()">{{ ort.text }}</option>
          }
        </select>
        <p role="status">{{ t(meldung()) }}</p>
        <button type="button" app-knopf [attr.aria-expanded]="scannt()" (click)="schalte()">
          {{ t('ort.scannen') }}
        </button>
        @if (scannt()) {
          <app-etikett-leser (gelesen)="waehle($event)" />
        }
      } @else {
        <p>{{ t('original.keineOrte') }}</p>
      }
      <a routerLink="/ablageorte">{{ t('original.zuDenOrten') }}</a>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 8px;
      width: 100%;
    }
    label {
      font-weight: 500;
    }
    p:empty {
      display: none;
    }
    select {
      width: 100%;
      min-height: var(--bedienhoehe);
      padding: 0 10px;
      color: inherit;
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
    }
  `,
})
export class Ortswahl {
  protected readonly t = inject(Texte).t;
  protected readonly fehlertext = fehlertext;

  readonly titel = input.required<string>();
  /** Id des Orts, der schon gewählt ist. */
  readonly bisher = input<string>();

  protected readonly orte = lies('/api/orte');
  protected readonly zurWahl = computed(() =>
    zurAuswahl(this.orte.hasValue() ? this.orte.value() : []),
  );
  protected readonly scannt = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly auswahl = viewChild<ElementRef<HTMLSelectElement>>('auswahl');

  protected schalte() {
    this.meldung.set(undefined);
    this.scannt.update((scannt) => !scannt);
  }

  protected waehle(nummer: number) {
    this.scannt.set(false);
    const ort = this.zurWahl().find((einer) => einer.nummer === nummer);
    const feld = this.auswahl()?.nativeElement;
    if (!ort || !feld) {
      this.meldung.set(angabe('etikett.ortFehlt'));
      return;
    }
    feld.value = ort.id;
    this.meldung.set(angabe('etikett.gewaehlt', { ort: ort.text }));
    feld.focus();
  }
}
