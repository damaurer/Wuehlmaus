import { Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { Knopf } from '../bausteine/knopf';
import { type Dokument, besitzerVon } from './besitzer';
import { beschreibe } from './original';
import { Vorschaubild } from './vorschaubild';
import { Texte } from '../sprache/texte';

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
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  readonly dokument = input.required<Dokument>();
  /** Mit der besten Stelle zur Frage. Dort öffnet sich das Dokument. */
  readonly seite = input<number>();
  readonly frage = input<string>();

  /** Statt der Datei steht dann der Text da. */
  protected readonly istNotiz = computed(() => this.dokument().notiz !== undefined);
  protected readonly beschreibe = beschreibe;
  protected readonly tag = this.texte.tag;
  protected readonly kalendertag = this.texte.kalendertag;
  protected readonly besitzer = computed(() => besitzerVon(this.dokument(), this.texte));
  protected readonly oeffnen = computed(() => {
    const seite = this.seite() ?? 1;
    const { titel } = this.dokument();
    return seite > 1
      ? {
          text: this.t('dokument.aufSeiteOeffnen', { seite }),
          vorgelesen: this.t('dokument.aufSeiteOeffnenVon', { seite, titel }),
        }
      : { text: this.t('dokument.oeffnen'), vorgelesen: this.t('dokument.oeffnenVon', { titel }) };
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
