import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, output, signal } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';

import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Schritt = components['schemas']['Schritt'];

const NACHSEHEN = 2_000;

const ARTEN: Record<Schritt['art'], Schluessel> = {
  ANTWORT: 'llm.test.antwort',
  FORMAT: 'llm.test.format',
  FUNKTIONEN: 'llm.test.funktionen',
  TEXTLAENGE: 'llm.test.textlaenge',
};

const ERGEBNISSE: Record<Schritt['ergebnis'], Schluessel> = {
  GUT: 'llm.test.geht',
  EINGESCHRAENKT: 'llm.test.eingeschraenkt',
  FEHLT: 'llm.test.gehtNicht',
};

/** Das LLM einstellen und testen, nur für den Verwalter. */
@Component({
  selector: 'app-sprachmodell',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './sprachmodell.html',
  styleUrls: ['./abschnitt.css', './sprachmodell.css'],
})
export class Sprachmodell {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  protected readonly llm = lies('/api/llm');

  /** Das LLM wurde eingestellt oder entfernt. */
  readonly geaendert = output();

  protected readonly offen = signal(false);
  /** Das Backend verlangt eine Bestätigung, weil die Adresse nicht im Heimnetz liegt. */
  protected readonly ausserhalb = signal(false);
  protected readonly entfernen = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  protected readonly angaben = computed(() =>
    this.llm.hasValue() ? this.llm.value().angaben : undefined,
  );

  protected readonly zustand = computed((): Schluessel | Angabe | undefined => {
    if (!this.llm.hasValue()) {
      return undefined;
    }
    const { zustand, problem, testLaeuft } = this.llm.value();
    switch (zustand) {
      case 'BEREIT':
        return testLaeuft ? 'llm.bereitTestLaeuft' : 'llm.bereit';
      case 'NICHT_BEREIT':
        return problem ?? 'llm.nichtBereit';
      case 'WIRD_GEPRUEFT':
        return testLaeuft ? 'llm.testLaeuft' : 'llm.wirdGeprueft';
      default:
        return 'llm.nichtEingestellt';
    }
  });

  protected readonly getestet = computed(() => {
    const am = this.llm.hasValue() && this.llm.value().getestetAm;
    return am ? this.t('llm.getestetAm', { zeitpunkt: this.texte.zeitpunkt(am) }) : '';
  });

  protected readonly beispiele = {
    beispiel: 'http://192.168.178.20:11434',
    selbesGeraet: 'http://host.docker.internal:11434',
  };

  /** Das Ergebnis steht in einem eigenen Element, davor, was geprüft wurde. */
  protected ergebnisVon({ art, ergebnis }: Schritt) {
    const { danach, davor } = this.texte.teile(ERGEBNISSE[ergebnis], 'was');
    return { davor: davor + this.t(ARTEN[art]), danach };
  }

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
    this.meldung.set(undefined);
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
    this.fertig(angabe('allgemein.gespeichert'));
    this.geaendert.emit();
  };

  protected async teste() {
    await this.versuche(async () => {
      await this.aenderung.sende('post', '/api/llm/test', {});
      this.fertig();
    });
  }

  protected async entferne() {
    await this.versuche(async () => {
      await this.aenderung.sende('delete', '/api/llm', {});
      this.entfernen.set(false);
      this.offen.set(false);
      this.fertig(angabe('llm.entfernt'));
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

  private fertig(meldung?: Angabe) {
    this.meldung.set(meldung);
    this.llm.reload();
  }
}
