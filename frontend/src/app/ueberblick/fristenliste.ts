import { Component, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { besitzerVon } from '../dokumente/besitzer';
import { Faktkarte } from '../dokumente/faktkarte';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Einspruch } from './einspruch';
import { googleKalender } from './google-kalender';

/** So lange stehen auch offene Rechnungen in ihrer Liste. */
const VERPASST_TAGE = 90;

export type Frist = components['schemas']['Frist'];

/**
 * Fristen untereinander, jede mit dem Link zu ihrer Stelle im Dokument. Offene lassen sich in den Kalender
 * übernehmen, und was von einem Bild abgelesen ist, zeigt den Ausschnitt zum Vergleichen.
 */
@Component({
  selector: 'app-fristenliste',
  imports: [Einspruch, Faktkarte, Knopf, RouterLink],
  templateUrl: './fristenliste.html',
  styleUrl: './fristenliste.css',
})
export class Fristenliste {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly fristen = input.required<readonly Frist[]>();
  /** Eine ist jetzt erledigt, wieder offen oder berichtigt. */
  readonly geaendert = output<void>();

  protected readonly google = googleKalender;
  /** Id der Angabe, die jemand gerade berichtigt. */
  protected readonly berichtigt = signal<string | undefined>(undefined);
  /** Lässt sich gleich wieder zurücknehmen, denn aus der Liste ist sie schon verschwunden. */
  protected readonly zuletzt = signal<Frist | undefined>(undefined);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);
  private readonly stand = viewChild.required<ElementRef<HTMLElement>>('stand');

  protected wem({ dokument }: Frist) {
    const wer = besitzerVon(dokument, this.texte);
    return dokument.absender ? `${dokument.absender} · ${wer}` : wer;
  }

  /** Was schon lange her ist, fällt nicht mehr auf, und nach einem Termin gibt es nichts nachzuholen. */
  protected verpasst({ tage, art, erledigt }: Frist) {
    return tage < 0 && tage >= -VERPASST_TAGE && art !== 'TERMIN' && !erledigt;
  }

  protected was({ angabe, rechenweg, ausVertrag }: Frist) {
    if (ausVertrag) {
      return this.t('frist.vertrag');
    }
    if (rechenweg) {
      return this.t('frist.einspruch');
    }
    return angabe.bezeichnung ?? this.t('fakt.art.frist');
  }

  /** Im Kalender steht ein Einspruch einige Tage vorher, deshalb nennt der Eintrag das Ende. */
  protected eintrag(frist: Frist) {
    return frist.rechenweg
      ? this.t('frist.einspruch.eintrag', { tag: this.texte.kalendertag(frist.tag) })
      : this.was(frist);
  }

  protected erledigtAm({ art, erledigt }: Frist) {
    const { person, am } = erledigt!;
    const tag = this.texte.kalendertag(am);
    if (art === 'ZAHLUNG') {
      return person
        ? this.t('frist.bezahltVon', { tag, person })
        : this.t('frist.bezahltAm', { tag });
    }
    return person
      ? this.t('frist.erledigtVon', { tag, person })
      : this.t('frist.erledigtAm', { tag });
  }

  /** Für den Namen eines Knopfs, der sonst in jeder Zeile gleich hieße. */
  protected namen(frist: Frist) {
    return { was: this.was(frist), titel: frist.dokument.titel };
  }

  protected kalenderdatei({ dokument, angabe }: Frist) {
    return `/api/dokumente/${dokument.nummer}/fristen/${angabe.id}/kalender?ngsw-bypass`;
  }

  /** Dann steht dort auch der Ausschnitt aus dem Bild. */
  protected zeigtKarte({ angabe }: Frist) {
    return angabe.pruefung === 'OFFEN' || this.berichtigt() === angabe.id;
  }

  /** Was als Text in der Datei stand, ist richtig gelesen. */
  protected berichtigbar({ angabe }: Frist) {
    return angabe.pruefung !== 'OFFEN' && (angabe.vomBild || angabe.pruefung === 'MENSCH');
  }

  protected async setzeErledigt(frist: Frist, erledigt: boolean) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/fristen/{angabe}/erledigt', {
        pfad: { nummer: frist.dokument.nummer, angabe: frist.angabe.id },
        inhalt: { erledigt },
      });
      const { titel } = frist.dokument;
      this.meldung.set(
        angabe(
          !erledigt
            ? 'frist.wiederOffen'
            : frist.art === 'ZAHLUNG'
              ? 'frist.bezahlt.gemeldet'
              : 'frist.erledigt.gemeldet',
          { titel },
        ),
      );
      this.zuletzt.set(erledigt ? frist : undefined);
      // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
      this.stand().nativeElement.focus();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
    this.geaendert.emit();
  }
}
