import { Component, inject, input, signal } from '@angular/core';
import { Knopf } from '../bausteine/knopf';
import { Symbolbild } from '../bausteine/symbol';
import { Texte } from '../sprache/texte';
import { ausFeld, ausFenster, enthaeltDateien } from './dateisammler';
import { Hochladen } from './hochladen';

/**
 * Wählt Dateien und Ordner aus. Solange die Ansicht offen ist, lassen sie sich auch irgendwo in das Fenster ziehen.
 * Was daraus wird, zeigt `app-hochladestand`.
 */
@Component({
  selector: 'app-hochladeknoepfe',
  imports: [Knopf, Symbolbild],
  template: `
    @if (knapp()) {
      <button
        type="button"
        app-knopf
        class="knapp"
        [attr.aria-label]="t('hochladen.dateien')"
        [title]="t('hochladen.dateien')"
        (click)="dateifeld.click()"
      >
        <app-symbol name="hochladen" />
      </button>
    } @else {
      <div class="knoepfe">
        <button type="button" app-knopf (click)="dateifeld.click()">
          <app-symbol name="hochladen" />{{ t('hochladen.dateien') }}
        </button>
        @if (kannOrdner) {
          <button type="button" app-knopf (click)="ordnerfeld.click()">
            {{ t('hochladen.ordner') }}
          </button>
        }
      </div>
      <p class="neben">
        <span class="maus">{{ t('hochladen.hierher') }}</span> {{ t('hochladen.archive') }}
      </p>
    }
    <input #dateifeld type="file" multiple hidden (change)="nimmAus(dateifeld)" />
    <input #ordnerfeld type="file" webkitdirectory hidden (change)="nimmAus(ordnerfeld)" />
    @if (schwebt()) {
      <div class="ziel" aria-hidden="true">
        <p>{{ t('hochladen.loslassen') }}</p>
      </div>
    }
  `,
  styleUrl: './hochladeknoepfe.css',
  host: {
    '(document:dragenter)': 'ziehe($event)',
    '(document:dragover)': 'ziehe($event)',
    '(document:dragleave)': 'verlasse($event)',
    '(document:drop)': 'lasseLos($event)',
  },
})
export class Hochladeknoepfe {
  protected readonly t = inject(Texte).t;
  private readonly hochladen = inject(Hochladen);

  /** Nur ein Knopf mit Symbol, wo wenig Platz ist. */
  readonly knapp = input(false);

  /** Nicht jedes Handy kann einen ganzen Ordner auswählen. */
  protected readonly kannOrdner = 'webkitdirectory' in HTMLInputElement.prototype;
  protected readonly schwebt = signal(false);

  protected nimmAus(feld: HTMLInputElement) {
    const funde = ausFeld(feld.files);
    feld.value = ''; // Sonst ließe sich dieselbe Datei nicht noch einmal wählen.
    if (funde.length) {
      void this.hochladen.nimm(funde);
    }
  }

  protected ziehe(ereignis: DragEvent) {
    if (enthaeltDateien(ereignis.dataTransfer)) {
      ereignis.preventDefault();
      ereignis.dataTransfer.dropEffect = 'copy';
      this.schwebt.set(true);
    }
  }

  protected verlasse({ relatedTarget }: DragEvent) {
    // Zwischen zwei Elementen im Fenster steht hier das nächste.
    if (!relatedTarget) {
      this.schwebt.set(false);
    }
  }

  protected lasseLos(ereignis: DragEvent) {
    this.schwebt.set(false);
    if (enthaeltDateien(ereignis.dataTransfer)) {
      // Sonst öffnet der Browser die Datei anstelle der App.
      ereignis.preventDefault();
      void this.hochladen.nimm(ausFenster(ereignis.dataTransfer));
    }
  }
}
