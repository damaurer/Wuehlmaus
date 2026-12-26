import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  DOCUMENT,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Zwischenablage } from '../bausteine/zwischenablage';
import { Ausschnitt } from '../dokumente/ausschnitt';
import { besitzerVon } from '../dokumente/besitzer';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Buchungsvorschlaege, type Paar } from './buchungsvorschlaege';
import { betragAus } from './vertragstexte';

type Zahlung = components['schemas']['Zahlung'];
type Frage = NonNullable<components['schemas']['Feld']['frage']>;
type Name = 'empfaenger' | 'iban' | 'betrag' | 'zweck';

const NAMEN: Record<Name, Schluessel> = {
  empfaenger: 'zahlung.empfaenger',
  iban: 'zahlung.iban',
  betrag: 'zahlung.betrag',
  zweck: 'zahlung.zweck',
};
const FRAGEN: Record<Frage, Schluessel> = {
  FEHLT: 'zahlung.frage.FEHLT',
  MEHRERE: 'zahlung.frage.MEHRERE',
  RATEN: 'zahlung.frage.RATEN',
  ABGELESEN: 'zahlung.frage.ABGELESEN',
  PRUEFZIFFER: 'zahlung.frage.PRUEFZIFFER',
  UNGEKLAERT: 'zahlung.frage.UNGEKLAERT',
  NEUES_KONTO: 'zahlung.frage.NEUES_KONTO',
  WIDERSPRUCH: 'zahlung.frage.WIDERSPRUCH',
  WAEHRUNG: 'zahlung.frage.WAEHRUNG',
  NICHT_IM_TEXT: 'zahlung.frage.NICHT_IM_TEXT',
};
const HINDERNISSE: Record<NonNullable<Zahlung['hindernis']>, Schluessel> = {
  GUTSCHRIFT: 'zahlung.hindernis.GUTSCHRIFT',
  SCHON_BEZAHLT: 'zahlung.hindernis.SCHON_BEZAHLT',
  LAND: 'zahlung.hindernis.LAND',
};

/** So groß ist ein Feld des Codes im gespeicherten Bild, in Pixeln. */
const FELD = 12;

/** In Vierergruppen, wie sie auf der Rechnung steht. */
export function gruppiert(iban: string) {
  return iban.replace(/(.{4})(?=.)/g, '$1 ');
}

/** Eine Rechnung bezahlen: die Angaben mit ihrer Fundstelle, der GiroCode und die Warnung vor einem neuen Konto. */
@Component({
  selector: 'app-zahlung',
  imports: [Ausschnitt, Buchungsvorschlaege, Eingabe, Formular, Knopf, RouterLink, Seite],
  templateUrl: './zahlung.html',
  styleUrls: ['./ueberblick.css', './vertraege.css', './zahlung.css'],
})
export class Zahlungsseite {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);
  private readonly zwischenablage = inject(Zwischenablage);
  private readonly fenster = inject(DOCUMENT);
  private readonly pfad = toSignal(inject(ActivatedRoute).paramMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly gruppiert = gruppiert;
  protected readonly fragen = FRAGEN;
  protected readonly hindernisse = HINDERNISSE;
  protected readonly nummer = computed(() => {
    const nummer = this.pfad().get('nummer') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });
  protected readonly zahlung = lies('/api/dokumente/{nummer}/zahlung', () => {
    const nummer = this.nummer();
    return nummer === undefined ? undefined : { pfad: { nummer } };
  });
  /** Was die Kontoexporte dazu sagen. */
  private readonly buchungen = lies('/api/dokumente/{nummer}/buchungen', () => {
    const nummer = this.nummer();
    return nummer === undefined ? undefined : { pfad: { nummer } };
  });
  protected readonly zugeordnet = computed(() => this.paare('zugeordnet'));
  protected readonly vorschlaege = computed(() => this.paare('vorschlaege'));

  protected readonly fehlt = computed(() => {
    const fehler = this.zahlung.error();
    return (
      this.nummer() === undefined || (fehler instanceof HttpErrorResponse && fehler.status === 404)
    );
  });

  protected readonly felder = computed(() => {
    if (!this.zahlung.hasValue()) {
      return [];
    }
    const zahlung = this.zahlung.value();
    return (Object.keys(NAMEN) as Name[]).map((feld) => ({
      feld,
      name: NAMEN[feld],
      ...zahlung[feld],
      gezeigt: this.gezeigt(feld, zahlung[feld].wert),
      auch: zahlung[feld].weitere.map((wert) => this.gezeigt(feld, wert)),
    }));
  });
  protected readonly bezahlt = computed(() =>
    this.zahlung.hasValue() ? this.zahlung.value().frist?.erledigt : undefined,
  );
  /** Es gibt nichts zu überweisen, also auch nichts zu vergleichen. */
  protected readonly nichtsZuZahlen = computed(() => {
    const hindernis = this.zahlung.hasValue() ? this.zahlung.value().hindernis : undefined;
    return !!this.bezahlt() || hindernis === 'GUTSCHRIFT' || hindernis === 'SCHON_BEZAHLT';
  });
  /** Ohne Bestätigung gibt es keinen Code, dann steht das Formular gleich da. */
  protected readonly bearbeitet = linkedSignal(() => {
    if (!this.zahlung.hasValue()) {
      return false;
    }
    const { code, bestaetigt, hindernis } = this.zahlung.value();
    return !code && !bestaetigt && !hindernis;
  });
  /** Der Absender hat bisher ein anderes Konto genannt als das, was hier steht oder jemand eingibt. */
  protected readonly neuesKonto = linkedSignal(
    () => this.zahlung.hasValue() && this.zahlung.value().konto?.art === 'ABWEICHEND',
  );

  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);
  private readonly stand = viewChild.required<ElementRef<HTMLElement>>('stand');

  private gezeigt(feld: Name, wert: string) {
    switch (feld) {
      case 'iban':
        return gruppiert(wert);
      case 'betrag':
        return wert && this.texte.euro(Number(wert));
      default:
        return wert;
    }
  }

  /** Für das Eingabefeld. */
  protected eingabe(feld: Name) {
    const wert = this.zahlung.value()?.[feld].wert ?? '';
    return feld === 'iban' ? gruppiert(wert) : feld === 'betrag' ? wert.replace('.', ',') : wert;
  }

  protected wem({ dokument }: Zahlung) {
    const wer = besitzerVon(dokument, this.texte);
    return dokument.absender ? `${dokument.absender} · ${wer}` : wer;
  }

  /** Banking-Apps nehmen Beträge ohne Eurozeichen und Tausenderpunkte an. */
  protected async kopiere({ feld, wert, name }: { feld: Name; wert: string; name: Schluessel }) {
    const geklappt = await this.zwischenablage.kopiere(
      feld === 'betrag' ? wert.replace('.', ',') : wert,
    );
    this.meldung.set(
      geklappt
        ? angabe('zahlung.kopiert', { was: this.t(name) })
        : angabe('betrachter.nichtKopiert'),
    );
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/zahlung', {
        pfad: { nummer: this.nummer()! },
        inhalt: {
          empfaenger: werte['empfaenger'],
          iban: werte['iban'],
          betrag: betragAus(werte['betrag']),
          zweck: werte['zweck'],
          neuesKonto: werte['neuesKonto'] === 'ja',
        },
      });
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 409) {
        this.neuesKonto.set(true);
      }
      throw fehler;
    }
    this.melde(angabe('zahlung.bestaetigt'));
  };

  protected async setzeBezahlt(erledigt: boolean) {
    const frist = this.zahlung.value()?.frist;
    if (!frist || this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/fristen/{angabe}/erledigt', {
        pfad: { nummer: frist.dokument.nummer, angabe: frist.angabe.id },
        inhalt: { erledigt },
      });
      this.melde(
        angabe(erledigt ? 'frist.bezahlt.gemeldet' : 'frist.wiederOffen', {
          titel: frist.dokument.titel,
        }),
      );
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  /** Wer am Handy bezahlt, kann den Bildschirm nicht abfotografieren. Viele Apps lesen den Code aus einem Bild. */
  protected speichereBild({ pfad, seite }: components['schemas']['GiroCode']) {
    const flaeche = this.fenster.createElement('canvas');
    flaeche.width = flaeche.height = seite * FELD;
    const stift = flaeche.getContext('2d')!;
    stift.fillStyle = '#fff';
    stift.fillRect(0, 0, flaeche.width, flaeche.height);
    stift.scale(FELD, FELD);
    stift.fillStyle = '#000';
    stift.fill(new Path2D(pfad));
    const link = this.fenster.createElement('a');
    link.href = flaeche.toDataURL('image/png');
    link.download = `girocode-${this.nummer()}.png`;
    link.click();
  }

  private paare(art: keyof components['schemas']['Rechnungsbuchungen']): Paar[] {
    if (!this.zahlung.hasValue() || !this.buchungen.hasValue()) {
      return [];
    }
    const rechnung = this.zahlung.value().dokument;
    return this.buchungen.value()[art].map((buchung) => ({ rechnung, buchung }));
  }

  protected melde(meldung: Angabe) {
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich. Solange die Meldung leer ist, nimmt sie keinen an.
    afterNextRender(() => this.stand().nativeElement.focus(), { injector: this.injector });
    this.zahlung.reload();
    this.buchungen.reload();
  }
}
