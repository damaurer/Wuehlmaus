import {
  Component,
  type ElementRef,
  afterRenderEffect,
  inject,
  output,
  signal,
  viewChild,
} from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Konto = components['schemas']['Konto'];

/** Erst für ein offenes Konto, dann für ein gesperrtes. */
const ROLLEN: Record<Konto['rolle'], [Schluessel, Schluessel]> = {
  VERWALTER: ['personen.verwalter', 'personen.verwalterGesperrt'],
  NUTZER: ['personen.nutzer', 'personen.nutzerGesperrt'],
};

/** Der Wechsel zur jeweils anderen Rolle, mit dem, was die Rückfrage dazu sagt. */
const WECHSEL: Record<
  Konto['rolle'],
  {
    neu: Konto['rolle'];
    knopf: Schluessel;
    wen: Schluessel;
    frage: Schluessel;
    folgen: Schluessel[];
    fertig: Schluessel;
  }
> = {
  VERWALTER: {
    neu: 'NUTZER',
    knopf: 'personen.zumNutzer',
    wen: 'personen.zumNutzerWen',
    frage: 'personen.zumNutzerFrage',
    folgen: ['personen.zumNutzerFolge'],
    fertig: 'personen.istNutzer',
  },
  NUTZER: {
    neu: 'VERWALTER',
    knopf: 'personen.zumVerwalter',
    wen: 'personen.zumVerwalterWen',
    frage: 'personen.zumVerwalterFrage',
    folgen: ['personen.zumVerwalterFolge', 'personen.zumVerwalterZugriff'],
    fertig: 'personen.istVerwalter',
  },
};

/** Konten verwalten, nur für den Verwalter. */
@Component({
  selector: 'app-personen',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './personen.html',
  styleUrl: './abschnitt.css',
})
export class Personen {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  protected readonly ich = inject(Anmeldung).person;
  protected readonly rollen = ROLLEN;
  protected readonly konten = lies('/api/personen');

  /** Ein Konto kam dazu oder hat sich geändert. */
  readonly geaendert = output();

  /** Welches Formular offen ist: die Id einer Person oder `neu`. */
  protected readonly offen = signal('');
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  /** Id der Person, bei der die Rückfrage zur Rolle steht. */
  protected readonly gefragt = signal('');
  protected readonly laeuft = signal(false);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');
  private readonly rueckfrage = viewChild<ElementRef<HTMLElement>>('rueckfrage');

  constructor() {
    // Der angetippte Knopf ist dann weg.
    afterRenderEffect(() => this.rueckfrage()?.nativeElement.focus());
  }

  protected rolle(konto: Konto) {
    return WECHSEL[konto.rolle];
  }

  protected frage(id: string) {
    this.meldung.set(undefined);
    this.offen.set('');
    this.gefragt.set(id);
  }

  protected brichAb() {
    this.gefragt.set('');
    this.status().nativeElement.focus({ preventScroll: true });
  }

  protected async aendereRolle(konto: Konto) {
    const { neu, fertig } = this.rolle(konto);
    this.laeuft.set(true);
    try {
      await this.aenderung.sende('put', '/api/personen/{id}/rolle', {
        pfad: { id: konto.id },
        inhalt: { rolle: neu },
      });
      this.fertig(angabe(fertig, { name: konto.name }));
    } catch (fehler) {
      this.gefragt.set('');
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
      setTimeout(() => this.status().nativeElement.focus());
    }
  }

  protected oeffne(formular: string) {
    this.meldung.set(undefined);
    this.gefragt.set('');
    this.offen.update((bisher) => (bisher === formular ? '' : formular));
  }

  protected readonly legeAn = async (werte: Record<string, string>) => {
    const { name, anmeldename, passwort } = werte;
    const rolle = werte['rolle'] as Konto['rolle'];
    await this.aenderung.sende('post', '/api/personen', {
      inhalt: { name, anmeldename, passwort, rolle },
    });
    this.fertig(angabe('personen.angelegt', { name }));
  };

  protected setzeZurueck(konto: Konto) {
    return async (werte: Record<string, string>) => {
      await this.aenderung.sende('put', '/api/personen/{id}/passwort', {
        pfad: { id: konto.id },
        inhalt: { passwort: werte['passwort'] },
      });
      this.fertig(angabe('personen.zurueckgesetzt', { name: konto.name }));
    };
  }

  protected async sperre(konto: Konto) {
    try {
      const pfad = { id: konto.id };
      if (konto.aktiv) {
        await this.aenderung.sende('put', '/api/personen/{id}/sperre', { pfad });
        this.fertig(angabe('personen.gesperrt', { name: konto.name }));
      } else {
        await this.aenderung.sende('delete', '/api/personen/{id}/sperre', { pfad });
        this.fertig(angabe('personen.entsperrt', { name: konto.name }));
      }
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
  }

  private fertig(meldung: Angabe) {
    this.offen.set('');
    this.gefragt.set('');
    this.meldung.set(meldung);
    this.konten.reload();
    this.geaendert.emit();
  }
}
