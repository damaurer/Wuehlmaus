import { Location } from '@angular/common';
import { Injectable, inject } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';

/** Die Namen vergibt `Anbieteranmeldung` im Backend. */
const TEXTE: Record<string, Schluessel> = {
  verknuepft: 'anbieter.ergebnis.verknuepft',
  unbekannt: 'anbieter.ergebnis.unbekannt',
  gesperrt: 'konto.fehler.gesperrtBeimAnmelden',
  abgebrochen: 'anbieter.ergebnis.abgebrochen',
  abgelaufen: 'anbieter.ergebnis.abgelaufen',
  ungueltig: 'anbieter.ergebnis.ungueltig',
  gestoert: 'anbieter.ergebnis.gestoert',
  vergeben: 'anbieter.ergebnis.vergeben',
  abgemeldet: 'anbieter.ergebnis.abgemeldet',
};

/**
 * Wie es beim Anmeldedienst ausging. Das Backend schickt den Browser mit `?anbieter=…` zurück. Die Angabe
 * verschwindet gleich aus der Adresse, sonst stünde die Meldung nach jedem Neuladen wieder da.
 */
@Injectable({ providedIn: 'root' })
export class Anbieterergebnis {
  readonly text: Schluessel | undefined;

  constructor() {
    const adresse = inject(Location);
    const [pfad, suche = ''] = adresse.path().split('?');
    const angaben = new URLSearchParams(suche);
    const ergebnis = angaben.get('anbieter');
    if (ergebnis === null) {
      return;
    }
    this.text = Object.hasOwn(TEXTE, ergebnis) ? TEXTE[ergebnis] : undefined;
    angaben.delete('anbieter');
    adresse.replaceState(pfad, angaben.toString());
  }
}
