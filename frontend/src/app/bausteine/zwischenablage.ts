import { DOCUMENT, Injectable, inject } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class Zwischenablage {
  private readonly dokument = inject(DOCUMENT);

  /** Der neue Weg geht nur über HTTPS, im Heimnetz läuft die Wühlmaus aber auch ohne. */
  async kopiere(text: string): Promise<boolean> {
    try {
      await this.dokument.defaultView!.navigator.clipboard.writeText(text);
      return true;
    } catch {
      return this.kopiereUeberFeld(text);
    }
  }

  private kopiereUeberFeld(text: string) {
    const vorher = this.dokument.activeElement as HTMLElement | null;
    const feld = this.dokument.createElement('textarea');
    feld.value = text;
    feld.style.position = 'fixed';
    feld.style.opacity = '0';
    this.dokument.body.append(feld);
    feld.select();
    try {
      return this.dokument.execCommand('copy');
    } catch {
      return false;
    } finally {
      feld.remove();
      vorher?.focus();
    }
  }
}
