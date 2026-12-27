import { Component, computed, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Fassungsliste } from '../dokumente/fassungsliste';
import { Texte } from '../sprache/texte';
import { SCHREIBEN, type Schreibenart } from './arten';

/** Welche Schreiben sich zu einem Dokument vorbereiten lassen und welche schon dort liegen. Sonst leer. */
@Component({
  selector: 'app-schreiben-abschnitt',
  imports: [Fassungsliste, Knopf, RouterLink],
  template: `
    @if (auswahl(); as wahl) {
      <h2>{{ t('schreiben.titel') }}</h2>
      @if (wahl.moeglich.length) {
        <div class="knoepfe">
          @for (art of wahl.moeglich; track art) {
            <a app-knopf [routerLink]="adresse(art)">{{ t(schreiben[art].vorbereiten) }}</a>
          }
        </div>
      }
      <app-fassungsliste
        [titel]="'schreiben.abgelegt'"
        [nummer]="nummer()"
        [fassungen]="wahl.abgelegte"
        (geloescht)="ladeNeu()"
      />
    }
  `,
  styleUrl: '../dokumente/einordnung-abschnitt.css',
  styles: `
    :host:empty {
      display: none;
    }
  `,
})
export class SchreibenAbschnitt {
  protected readonly t = inject(Texte).t;
  protected readonly schreiben = SCHREIBEN;

  readonly nummer = input.required<number>();
  /** Ein Schreiben ist gelöscht, am Dokument stehen seine Dateien. */
  readonly veraltet = output();

  private readonly gelesen = lies('/api/dokumente/{nummer}/schreiben', () => ({
    pfad: { nummer: this.nummer() },
  }));
  protected readonly auswahl = computed(() => {
    const auswahl = this.gelesen.hasValue() ? this.gelesen.value() : undefined;
    return auswahl?.moeglich.length || auswahl?.abgelegte.length ? auswahl : undefined;
  });

  /** Gekündigt wird der Vertrag, auch wenn hier nur ein Nachtrag zu ihm offen ist. */
  protected adresse(art: Schreibenart) {
    const vertrag = art === 'KUENDIGUNG' ? this.auswahl()?.vertrag : undefined;
    return ['/dokumente', vertrag ?? this.nummer(), 'schreiben', art.toLowerCase()];
  }

  protected ladeNeu() {
    this.gelesen.reload();
    this.veraltet.emit();
  }
}
