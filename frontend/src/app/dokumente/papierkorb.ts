import {
  Component,
  type ElementRef,
  afterRenderEffect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { BleibendeDateien } from './bleibende-dateien';

type Geloeschtes = components['schemas']['Geloeschtes'];

/** Alles Gelöschte, das sich noch zurückholen lässt. Nur hier geht es auch endgültig weg. */
@Component({
  selector: 'app-papierkorb',
  imports: [BleibendeDateien, Knopf, RouterLink, Seite],
  templateUrl: './papierkorb.html',
  styleUrl: './papierkorb.css',
})
export class Papierkorb {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly tag = this.texte.tag;
  private readonly aenderung = inject(Aenderung);

  protected readonly fehlertext = fehlertext;
  protected readonly papierkorb = lies('/api/papierkorb');
  /** Nummer des Dokuments, bei dem die Rückfrage steht. */
  protected readonly gefragt = signal<number | undefined>(undefined);
  protected readonly laeuft = signal(false);
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');
  private readonly rueckfrage = viewChild<ElementRef<HTMLElement>>('rueckfrage');

  constructor() {
    // Der angetippte Knopf ist dann weg.
    afterRenderEffect(() => this.rueckfrage()?.nativeElement.focus());
  }

  protected frage(nummer: number) {
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
    this.gefragt.set(nummer);
  }

  protected brichAb() {
    this.gefragt.set(undefined);
    this.meldung().nativeElement.focus({ preventScroll: true });
  }

  protected holeZurueck({ nummer, titel }: Geloeschtes) {
    return this.fuehreAus(angabe('papierkorb.zurueckgeholt', { titel }), () =>
      this.aenderung.sende('post', '/api/papierkorb/{nummer}/wiederherstellung', {
        pfad: { nummer },
      }),
    );
  }

  protected entferne({ nummer, titel }: Geloeschtes) {
    return this.fuehreAus(angabe('papierkorb.weg', { titel }), () =>
      this.aenderung.sende('delete', '/api/papierkorb/{nummer}', { pfad: { nummer } }),
    );
  }

  private async fuehreAus(ergebnis: Angabe, arbeit: () => Promise<unknown>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
    try {
      await arbeit();
      this.ergebnis.set(ergebnis);
      this.gefragt.set(undefined);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
      this.papierkorb.reload();
      // Der Eintrag mit dem angetippten Knopf verschwindet.
      this.meldung().nativeElement.focus();
    }
  }
}
