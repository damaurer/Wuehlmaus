import { Component, inject, signal } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { fehlertext } from '../api/api';
import { KiHinweis } from './ki-hinweis';
import { type Angabe, Texte } from './texte';

/** Wählt die Sprache der Oberfläche. Gibt es nur eine, ist nichts zu sehen. */
@Component({
  selector: 'app-sprachwahl',
  imports: [KiHinweis],
  template: `
    @if (angebot().length > 1) {
      <label for="sprachwahl">{{ t('sprache.titel') }}</label>
      <select #feld id="sprachwahl" (change)="waehle(feld)">
        @for (eintrag of angebot(); track eintrag.code) {
          <option
            [value]="eintrag.code"
            [lang]="eintrag.code"
            [dir]="eintrag.richtung ?? 'ltr'"
            [selected]="eintrag === sprache()"
          >
            {{ eintrag.name }}
          </option>
        }
      </select>
      @if (fehler()) {
        <p role="alert">{{ t(fehler()) }}</p>
      }
    }
    <app-ki-hinweis />
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 6px;
      width: 100%;
      max-width: 26rem;
    }
    label {
      font-weight: 500;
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
    /* Die Namen fremder Schriften zeigt das Gerät selbst, sonst lüde die Liste alle Schriften nach. */
    option {
      font-family: system-ui;
    }
  `,
})
export class Sprachwahl {
  private readonly texte = inject(Texte);
  private readonly anmeldung = inject(Anmeldung);
  protected readonly t = this.texte.t;
  protected readonly angebot = this.texte.angebot;
  protected readonly sprache = this.texte.sprache;
  protected readonly fehler = signal<Angabe | undefined>(undefined);

  protected async waehle(feld: HTMLSelectElement) {
    this.fehler.set(undefined);
    try {
      await this.anmeldung.waehleSprache(feld.value);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      feld.value = this.sprache().code;
    }
  }
}
