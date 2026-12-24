import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { tag } from '../anmeldung/zeitpunkt';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Dokument, besitzerVon } from './besitzer';
import { MarkierterText, auszug } from './fundstelle';
import { Vorschaubild } from './vorschaubild';

/**
 * Ein gefundenes Dokument mit allem, was man braucht, ohne es zu öffnen. Alle Angaben kommen aus der
 * Datenbank, nie aus der Antwort eines LLM.
 */
@Component({
  selector: 'app-dokumentkarte',
  imports: [Knopf, MarkierterText, RouterLink, Vorschaubild],
  templateUrl: './dokumentkarte.html',
  styleUrl: './dokumentkarte.css',
})
export class Dokumentkarte {
  readonly dokument = input.required<Dokument>();
  /** Die beste Stelle zur Frage. Dort öffnet sich das Dokument. */
  readonly stelle = input<components['schemas']['Stelle']>();
  readonly frage = input<string>();
  /** Wo das Original auf Papier liegt. */
  readonly papierort = input<string>();

  protected readonly tag = tag;
  protected readonly besitzer = computed(() => besitzerVon(this.dokument()));
  protected readonly auszug = computed(() => {
    const stelle = this.stelle();
    return stelle && auszug(stelle.text, stelle.marken);
  });
  protected readonly oeffnen = computed(() => {
    const stelle = this.stelle();
    return stelle ? `Auf Seite ${stelle.seite} öffnen` : 'Öffnen';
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
