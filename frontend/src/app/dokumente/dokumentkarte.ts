import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { kalendertag, tag } from '../anmeldung/zeitpunkt';
import { Knopf } from '../bausteine/knopf';
import { type Dokument, besitzerVon } from './besitzer';
import { Vorschaubild } from './vorschaubild';

/**
 * Ein gefundenes Dokument mit allem, was man braucht, ohne es zu öffnen. Alle Angaben kommen aus der
 * Datenbank, nie aus der Antwort eines LLM.
 */
@Component({
  selector: 'app-dokumentkarte',
  imports: [Knopf, RouterLink, Vorschaubild],
  templateUrl: './dokumentkarte.html',
  styleUrl: './dokumentkarte.css',
})
export class Dokumentkarte {
  readonly dokument = input.required<Dokument>();
  /** Mit der besten Stelle zur Frage. Dort öffnet sich das Dokument. */
  readonly seite = input<number>();
  readonly frage = input<string>();
  /** Wo das Original auf Papier liegt. */
  readonly papierort = input<string>();

  protected readonly tag = tag;
  protected readonly kalendertag = kalendertag;
  protected readonly besitzer = computed(() => besitzerVon(this.dokument()));
  protected readonly oeffnen = computed(() => {
    const seite = this.seite() ?? 1;
    return seite > 1 ? `Auf Seite ${seite} öffnen` : 'Öffnen';
  });
  /** Ordner und Name der Datei. Ganz oben liegt sie in keinem Ordner. */
  protected readonly datei = computed(() => {
    const pfad = this.dokument().pfad;
    if (pfad === undefined) {
      return undefined;
    }
    const grenze = pfad.lastIndexOf('/');
    return {
      ordner: grenze < 0 ? undefined : pfad.slice(0, grenze),
      name: pfad.slice(grenze + 1),
    };
  });
}
