import {
  Component,
  ElementRef,
  computed,
  inject,
  input,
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
import { Zwischenablage } from '../bausteine/zwischenablage';
import { type Angabe, Texte } from '../sprache/texte';
import { Ausschnitt } from './ausschnitt';
import { Inhaberwahl } from './inhaberwahl';

export type Fakt = components['schemas']['Faktangabe'];

const ARTEN: Record<Fakt['art'], Schluessel> = {
  IBAN: 'fakt.art.iban',
  STEUER_ID: 'fakt.art.steuerId',
  STEUERNUMMER: 'fakt.art.steuernummer',
  NUMMER: 'fakt.art.nummer',
  BETRAG: 'fakt.art.betrag',
  FRIST: 'fakt.art.frist',
  DATUM: 'fakt.art.datum',
  BESCHEIDDATUM: 'fakt.art.bescheiddatum',
  VERTRAG: 'fakt.art.vertrag',
  ANSCHRIFT: 'fakt.art.anschrift',
  GEBURTSDATUM: 'fakt.art.geburtsdatum',
  SONSTIGES: 'fakt.art.sonstiges',
};

/** Alles andere gehört niemandem. */
const NUMMERN: readonly Fakt['art'][] = ['IBAN', 'STEUER_ID', 'STEUERNUMMER', 'NUMMER'];

/**
 * Ein aus einem Dokument ausgelesener Wert. Was von einem Bild abgelesen und noch ungeprüft ist, lässt sich
 * hier bestätigen oder berichtigen, und bei einer Nummer, wem sie gehört.
 */
@Component({
  selector: 'app-faktkarte',
  imports: [Ausschnitt, Eingabe, Formular, Inhaberwahl, Knopf, RouterLink],
  templateUrl: './faktkarte.html',
  styleUrl: './faktkarte.css',
  host: { '[class.gross]': 'gross()' },
})
export class Faktkarte {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly zwischenablage = inject(Zwischenablage);

  readonly fakt = input.required<Fakt>();
  /** Als Antwort auf eine Frage, mit dem Ausschnitt aus dem Bild. */
  readonly gross = input(false);
  /** Gehört nicht mehr zu denen, nach denen gefragt war. */
  readonly andererPerson = input(false);
  /** Jemand hat den Wert geprüft, oder es gibt ihn so nicht mehr. */
  readonly veraltet = output<void>();
  /** Auch wenn die Adresse schon dieselbe ist und sich deshalb sonst nichts täte. */
  readonly gezeigt = output<void>();

  protected readonly kalendertag = this.texte.kalendertag;
  protected readonly was = computed(
    () => this.fakt().bezeichnung ?? this.t(ARTEN[this.fakt().art]),
  );
  protected readonly wen = computed(() => {
    const { gemeinsam, personen, fremd } = this.fakt();
    return gemeinsam
      ? this.t('dokument.alleGemeinsam')
      : fremd
        ? this.t('fakt.fremd')
        : this.istNummer() && fremd === undefined
          ? this.t('fakt.wem.ungeklaert')
          : personen.join(', ');
  });
  protected readonly istNummer = computed(() => NUMMERN.includes(this.fakt().art));
  /** Steht sie bei jemandem, ist das vielleicht der Falsche. */
  protected readonly hatInhaber = computed(
    () => this.fakt().gemeinsam || this.fakt().personen.length > 0,
  );
  protected readonly haengtUm = signal(false);
  protected readonly ungeprueft = computed(() => this.fakt().pruefung === 'OFFEN');
  /** Mit einer richtigen Prüfziffer wäre der Wert nicht mehr offen. So lässt er sich nur berichtigen. */
  protected readonly pruefzifferFalsch = computed(
    () => this.ungeprueft() && ['IBAN', 'STEUER_ID'].includes(this.fakt().art),
  );
  protected readonly berichtigt = signal(false);
  protected readonly ausschnitt = computed(
    () => this.berichtigt() || (this.gross() && (this.fakt().vomBild || this.ungeprueft())),
  );

  protected readonly laeuft = signal(false);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly meldung = signal<Schluessel | undefined>(undefined);
  private readonly stand = viewChild.required<ElementRef<HTMLElement>>('stand');

  protected async kopiere() {
    const geklappt = await this.zwischenablage.kopiere(this.fakt().wert);
    this.meldung.set(geklappt ? 'fakt.kopiert' : 'betrachter.nichtKopiert');
  }

  protected async bestaetige() {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await this.pruefe(this.fakt().wert, 'fakt.bestaetigt');
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      this.veraltet.emit();
    } finally {
      this.laeuft.set(false);
    }
  }

  /** Für `app-formular`, dort steht auch, was nicht ging. */
  protected readonly berichtige = ({ wert }: Record<string, string>) =>
    this.pruefe(wert, 'fakt.berichtigt');

  private async pruefe(wert: string, meldung: Schluessel) {
    const { id, dokument } = this.fakt();
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/fakten/{id}/pruefung', {
      pfad: { nummer: dokument, id },
      inhalt: { wert },
    });
    this.berichtigt.set(false);
    this.melde(meldung);
  }

  protected umgehaengt() {
    this.haengtUm.set(false);
    this.melde('fakt.umgehaengt');
  }

  private melde(meldung: Schluessel) {
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
    this.stand().nativeElement.focus();
    this.veraltet.emit();
  }
}
