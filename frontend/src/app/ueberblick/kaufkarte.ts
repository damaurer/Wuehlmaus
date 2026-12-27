import { Component, inject, input, linkedSignal, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Kaufformular } from './kaufformular';

export type Kauf = components['schemas']['Kauf'];
type Garantiefund = components['schemas']['Garantiefund'];
type Unterlage = components['schemas']['Unterlage'];

const UNTERLAGEN: Record<Unterlage['art'], Schluessel> = {
  ANLEITUNG: 'kauf.unterlage.ANLEITUNG',
  GARANTIEKARTE: 'kauf.unterlage.GARANTIEKARTE',
  SONSTIGES: 'kauf.unterlage.SONSTIGES',
};

/** Ein Kauf mit Beleg, Garantie und Unterlagen und allem, was sich damit machen lässt. */
@Component({
  selector: 'app-kaufkarte',
  imports: [Kaufformular, Knopf, RouterLink],
  templateUrl: './kaufkarte.html',
  styleUrls: ['./ueberblick.css', './kaufkarte.css'],
})
export class Kaufkarte {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  protected readonly unterlagen = UNTERLAGEN;

  readonly kauf = input.required<Kauf>();
  /** Auf der Seite des Belegs selbst wäre der Link dorthin überflüssig. */
  readonly mitBeleg = input(true);
  /** Was sich geändert hat. Der Kauf ist damit veraltet. */
  readonly geaendert = output<Angabe>();

  protected readonly offen = linkedSignal({
    source: () => this.kauf().beleg.nummer,
    computation: () => false,
  });
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);

  protected gekauft({ gekauftAm, beleg: { absender } }: Kauf) {
    return this.t('kauf.gekauft', {
      tag: gekauftAm ? this.texte.kalendertag(gekauftAm) : 'unbekannt',
      haendler: absender ?? 'unbekannt',
    });
  }

  protected eingetragen(tag: string, vorbei: boolean) {
    return this.t('kauf.garantie.eingetragen', {
      tag: this.texte.kalendertag(tag),
      vorbei: String(vorbei),
    });
  }

  protected garantie({ art, bis, monate, abgelaufen }: Garantiefund) {
    return bis
      ? this.t('kauf.garantie.bis', {
          art,
          tag: this.texte.kalendertag(bis),
          vorbei: String(abgelaufen),
        })
      : this.t('kauf.garantie.dauer', { art, monate: monate ?? 0 });
  }

  protected gespeichert() {
    this.offen.set(false);
    this.geaendert.emit(angabe('kauf.gemeldet.geaendert', { name: this.kauf().name }));
  }

  protected keinKauf() {
    const { beleg, name } = this.kauf();
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/kauf', {
          pfad: { nummer: beleg.nummer },
          inhalt: { wunsch: 'AUSSCHLIESSEN' },
        }),
      angabe('kauf.gemeldet.keinKauf', { name }),
    );
  }

  protected setze({ dokument: { nummer, titel } }: Unterlage, passt: boolean) {
    const { beleg, name } = this.kauf();
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/kauf/unterlagen/{unterlage}', {
          pfad: { nummer: beleg.nummer, unterlage: nummer },
          inhalt: { passt },
        }),
      passt
        ? angabe('kauf.gemeldet.passt', { titel, name })
        : angabe('kauf.gemeldet.passtNicht', { titel, name }),
    );
  }

  private async sende(aufruf: () => Promise<unknown>, meldung: Angabe) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await aufruf();
      this.geaendert.emit(meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }
}
