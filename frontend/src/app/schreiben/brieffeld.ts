import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import type { Schreibenart } from './arten';

type Briefangabe = components['schemas']['Briefangabe'];
type Briefherkunft = components['schemas']['Briefherkunft'];

export const FELDER: Record<Briefangabe['feld'], Schluessel> = {
  NAME: 'schreiben.feld.name',
  ANSCHRIFT: 'schreiben.feld.anschrift',
  EMPFAENGER: 'schreiben.feld.empfaenger',
  DATUM: 'schreiben.feld.datum',
  VERTRAGSNUMMER: 'schreiben.feld.vertragsnummer',
  KUNDENNUMMER: 'schreiben.feld.kundennummer',
  RECHNUNGSNUMMER: 'schreiben.feld.rechnungsnummer',
  TERMIN: 'schreiben.feld.termin',
  ANLIEGEN: 'schreiben.feld.anliegen',
  NEUE_ANSCHRIFT: 'schreiben.feld.neueAnschrift',
  NEUE_IBAN: 'schreiben.feld.neueIban',
  GUELTIG_AB: 'schreiben.feld.gueltigAb',
  BETREFF: 'schreiben.feld.betreff',
  TEXT: 'schreiben.feld.text',
  UNTERSCHRIFT: 'formular.unterschrift',
};

/** Im Brief steht ein Tag als `31.12.2026`, das Eingabefeld braucht `2026-12-31`. */
const zurEingabe = (tag: string) => tag.split('.').reverse().join('-');
const ausEingabe = (tag: string) => tag.split('-').reverse().join('.');

/** Eine Angabe in einem Schreiben: was dort steht, woher sie kommt, und was die Person daraus macht. */
@Component({
  selector: 'app-brieffeld',
  imports: [Eingabe, Formular, Knopf, NgTemplateOutlet, RouterLink],
  templateUrl: './brieffeld.html',
  styleUrls: ['../dokumente/einordnung-abschnitt.css', './brieffeld.css'],
})
export class Brieffeld {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);

  /** An diesem Dokument hängt das Schreiben. */
  readonly nummer = input.required<number>();
  readonly art = input.required<Schreibenart>();
  readonly angabe = input.required<Briefangabe>();
  /** Ohne diese Angabe geht das Schreiben nicht hinaus. */
  readonly fehlt = input(false);
  readonly unterschrift =
    input.required<components['schemas']['Schreibenansicht']['unterschrift']>();
  /** Nur, wen das Dokument betrifft, kann es unterschreiben. */
  readonly unterschreiben = input(false);
  /** Es ist gespeichert. */
  readonly geaendert = output();

  protected readonly name = computed(() => this.t(FELDER[this.angabe().feld]));
  protected readonly id = computed(() => `brieffeld-${this.angabe().feld}`);
  protected readonly zumEingeben = computed(() => {
    const { form, wert = '' } = this.angabe();
    return form === 'TAG' ? zurEingabe(wert) : wert;
  });
  protected readonly offen = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly gemeldet = viewChild.required<ElementRef<HTMLElement>>('gemeldet');

  /** Dorthin, wo die Angabe steht. Fehlt, wenn es dazu keine Seite gibt. */
  protected zu({ art, stelle }: Briefherkunft) {
    switch (art) {
      case 'ANGABEN':
        return { weg: '/einstellungen/angaben' };
      case 'UMZUG':
        return { weg: '/ueberblick/umzug' };
      case 'UNTERSCHRIFT':
        return { weg: '/einstellungen/unterschrift' };
      case 'VERTRAG':
        return { weg: `/ueberblick/vertraege/${stelle!.dokument}` };
      case 'DOKUMENT':
        return {
          weg: `/dokumente/${stelle!.dokument}`,
          stelle: stelle!.seite
            ? { seite: stelle!.seite, stelle: `${stelle!.anfang}-${stelle!.ende}` }
            : undefined,
        };
      default:
        return undefined;
    }
  }

  protected oeffne() {
    this.meldung.set(undefined);
    this.offen.set(true);
  }

  /** Für `app-formular`, das Fehler selbst zeigt. */
  protected readonly speichere = ({ wert }: Record<string, string>) =>
    this.sende(this.angabe().form === 'TAG' ? ausEingabe(wert) : wert);

  /** @param wert `undefined`, damit wieder der Vorschlag gilt */
  protected async setze(wert: string | undefined, meldung?: Schluessel) {
    this.fehler.set(undefined);
    try {
      await this.sende(wert, meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }

  private async sende(
    wert: string | undefined,
    meldung: Schluessel = 'formular.gemeldet.geaendert',
  ) {
    const feld = this.angabe().feld;
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/schreiben/{art}/felder/{feld}', {
      pfad: { nummer: this.nummer(), art: this.art(), feld },
      inhalt: { wert },
    });
    this.offen.set(false);
    this.meldung.set(angabe(meldung, { feld: this.name() }));
    // Der Knopf, der gerade den Fokus hatte, verschwindet meistens.
    afterNextRender(() => this.gemeldet().nativeElement.focus(), { injector: this.injector });
    this.geaendert.emit();
  }
}
