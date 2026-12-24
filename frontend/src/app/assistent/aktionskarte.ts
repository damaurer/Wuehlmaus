import {
  Component,
  ElementRef,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';

import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { OffeneVorschlaege } from '../eingang/offene-vorschlaege';
import { type Angabe, Texte } from '../sprache/texte';

type Aktion = components['schemas']['Aktionskarte'];

/**
 * Eine vorbereitete Änderung. Sie gilt erst, wenn die Person sie hier ausführt, und lässt sich danach
 * rückgängig machen. Was die Karte zeigt, kommt aus dem Backend und nie vom LLM.
 */
@Component({
  selector: 'app-aktionskarte',
  imports: [Knopf],
  templateUrl: './aktionskarte.html',
  styleUrl: './aktionskarte.css',
})
export class Aktionskarte {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly offene = inject(OffeneVorschlaege);

  readonly aktion = input.required<Aktion>();
  /** Etwas ist geschehen oder nicht mehr möglich. Was auf der Seite steht, kann veraltet sein. */
  readonly veraltet = output<void>();

  protected readonly zeitpunkt = this.texte.zeitpunkt;
  protected readonly zustand = linkedSignal(() => this.aktion().zustand);
  protected readonly laeuft = signal(false);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly stand = viewChild.required<ElementRef<HTMLElement>>('stand');

  protected fuehreAus() {
    const { id, pruefwert } = this.aktion();
    return this.wechsle('AUSGEFUEHRT', () =>
      this.aenderung.sende('post', '/api/aktionen/{id}/ausfuehrung', {
        pfad: { id },
        inhalt: { pruefwert },
      }),
    );
  }

  protected lehneAb() {
    return this.wechsle('ABGELEHNT', () =>
      this.aenderung.sende('post', '/api/aktionen/{id}/ablehnung', {
        pfad: { id: this.aktion().id },
      }),
    );
  }

  protected nimmZurueck() {
    return this.wechsle('ZURUECKGENOMMEN', () =>
      this.aenderung.sende('post', '/api/aktionen/{id}/ruecknahme', {
        pfad: { id: this.aktion().id },
      }),
    );
  }

  private async wechsle(danach: Aktion['zustand'], arbeit: () => Promise<unknown>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await arbeit();
      this.zustand.set(danach);
      // Der angetippte Knopf verschwindet.
      this.stand().nativeElement.focus();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
      this.veraltet.emit();
      this.offene.ladeNeu();
    }
  }
}
