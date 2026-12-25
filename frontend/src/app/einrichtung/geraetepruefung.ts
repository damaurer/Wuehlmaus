import { Component, computed, effect, inject, linkedSignal, output } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Texte } from '../sprache/texte';

type Befund = components['schemas']['Befund'];

const NACHSEHEN = 5_000;

const PUNKTE: Record<Befund['punkt'], Schluessel> = {
  ABLAGE: 'geraetepruefung.punkt.ablage',
  ARCHIV: 'geraetepruefung.punkt.archiv',
  BESTAND: 'geraetepruefung.punkt.bestand',
  HAUPTSCHLUESSEL: 'geraetepruefung.punkt.hauptschluessel',
  ZUGRIFF: 'geraetepruefung.punkt.zugriff',
  VERSCHLUESSELUNG: 'geraetepruefung.punkt.verschluesselung',
};

const ERGEBNISSE: Record<Befund['ergebnis'], Schluessel> = {
  GUT: 'geraetepruefung.gut',
  FREIWILLIG: 'geraetepruefung.freiwillig',
  FEHLT: 'geraetepruefung.fehlt',
};

/** Was auf dem Gerät selbst einzustellen ist, mit Zeile und Befehl. Prüft von selbst immer wieder. */
@Component({
  selector: 'app-geraetepruefung',
  templateUrl: './geraetepruefung.html',
  styleUrl: './geraetepruefung.css',
})
export class Geraetepruefung {
  protected readonly t = inject(Texte).t;

  /** Es fehlt etwas anderes als vorher oder nichts mehr. */
  readonly geaendert = output();

  protected readonly geladen = lies('/api/einrichtung/geraet');
  /** Bleibt stehen, während das Backend neu startet. Die Befehle dafür stehen ja hier. */
  protected readonly befunde = linkedSignal<Befund[] | undefined, Befund[] | undefined>({
    source: () => (this.geladen.hasValue() ? this.geladen.value() : undefined),
    computation: (neu, vorher) => neu ?? vorher?.value,
  });
  private readonly fehlt = computed(() =>
    this.befunde()
      ?.filter(({ ergebnis }) => ergebnis === 'FEHLT')
      .map(({ punkt }) => punkt)
      .join(),
  );

  protected readonly punkte = PUNKTE;
  protected readonly ergebnisse = ERGEBNISSE;

  constructor() {
    effect((aufraeumen) => {
      if (this.geladen.isLoading()) {
        return;
      }
      const warten = setTimeout(() => this.geladen.reload(), NACHSEHEN);
      aufraeumen(() => clearTimeout(warten));
    });
    let vorher: string | undefined;
    effect(() => {
      const fehlt = this.fehlt();
      if (vorher !== undefined && fehlt !== vorher) {
        this.geaendert.emit();
      }
      vorher = fehlt;
    });
  }
}
