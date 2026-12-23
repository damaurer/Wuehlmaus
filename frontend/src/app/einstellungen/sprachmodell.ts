import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, output, signal } from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { zeitpunkt } from '../anmeldung/zeitpunkt';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';

type Schritt = components['schemas']['Schritt'];

const NACHSEHEN = 2_000;

/** Das LLM einstellen und testen, nur für den Verwalter. */
@Component({
  selector: 'app-sprachmodell',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './sprachmodell.html',
  styleUrls: ['./abschnitt.css', './sprachmodell.css'],
})
export class Sprachmodell {
  private readonly aenderung = inject(Aenderung);
  protected readonly llm = lies('/api/llm');

  /** Das LLM wurde eingestellt oder entfernt. */
  readonly geaendert = output();

  protected readonly offen = signal(false);
  /** Das Backend verlangt eine Bestätigung, weil die Adresse nicht im Heimnetz liegt. */
  protected readonly ausserhalb = signal(false);
  protected readonly entfernen = signal(false);
  protected readonly meldung = signal('');

  protected readonly angaben = computed(() =>
    this.llm.hasValue() ? this.llm.value().angaben : undefined,
  );

  protected readonly zustand = computed(() => {
    if (!this.llm.hasValue()) {
      return '';
    }
    const { zustand, problem, testLaeuft } = this.llm.value();
    switch (zustand) {
      case 'BEREIT':
        return testLaeuft ? 'Das LLM ist bereit, der Test läuft.' : 'Das LLM ist bereit.';
      case 'NICHT_BEREIT':
        return problem ?? 'Das LLM ist nicht bereit.';
      case 'WIRD_GEPRUEFT':
        return testLaeuft ? 'Der Verbindungstest läuft.' : 'Das LLM wird geprüft …';
      default:
        return 'Es ist noch kein LLM eingestellt.';
    }
  });

  protected readonly getestet = computed(() => {
    const am = this.llm.hasValue() && this.llm.value().getestetAm;
    return am ? `Zuletzt getestet am ${zeitpunkt(am)}` : '';
  });

  protected readonly arten: Record<Schritt['art'], string> = {
    ANTWORT: 'Antwort',
    FORMAT: 'Festes Format',
    FUNKTIONEN: 'Funktionsaufrufe',
    TEXTLAENGE: 'Textlänge',
  };

  protected readonly ergebnisse: Record<Schritt['ergebnis'], string> = {
    GUT: 'geht',
    EINGESCHRAENKT: 'eingeschränkt',
    FEHLT: 'geht nicht',
  };

  constructor() {
    // Ein Test dauert Minuten, seine Schritte erscheinen nach und nach.
    effect((aufraeumen) => {
      if (!this.llm.hasValue()) {
        return;
      }
      const { zustand, testLaeuft } = this.llm.value();
      if (testLaeuft || zustand === 'WIRD_GEPRUEFT') {
        const warten = setTimeout(() => this.llm.reload(), NACHSEHEN);
        aufraeumen(() => clearTimeout(warten));
      }
    });
  }

  protected oeffne() {
    this.meldung.set('');
    this.ausserhalb.set(false);
    this.entfernen.set(false);
    this.offen.update((offen) => !offen);
  }

  protected adresseGeaendert(ereignis: Event) {
    if ((ereignis.target as HTMLInputElement).name === 'adresse') {
      this.ausserhalb.set(false);
    }
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    const { adresse, modell, schluessel } = werte;
    try {
      await this.aenderung.sende('put', '/api/llm', {
        inhalt: {
          adresse,
          modell,
          schluessel: schluessel || undefined,
          ausserhalbBestaetigt: werte['bestaetigt'] === 'ja',
        },
      });
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 409) {
        this.ausserhalb.set(true);
      }
      throw fehler;
    }
    this.offen.set(false);
    this.ausserhalb.set(false);
    this.fertig('Gespeichert.');
    this.geaendert.emit();
  };

  protected async teste() {
    await this.versuche(async () => {
      await this.aenderung.sende('post', '/api/llm/test', {});
      this.fertig('');
    });
  }

  protected async entferne() {
    await this.versuche(async () => {
      await this.aenderung.sende('delete', '/api/llm', {});
      this.entfernen.set(false);
      this.offen.set(false);
      this.fertig('Das LLM ist entfernt, sein Schlüssel ist gelöscht.');
      this.geaendert.emit();
    });
  }

  private async versuche(arbeit: () => Promise<void>) {
    try {
      await arbeit();
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
  }

  private fertig(meldung: string) {
    this.meldung.set(meldung);
    this.llm.reload();
  }
}
