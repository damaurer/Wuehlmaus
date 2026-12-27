import {
  Component,
  type ElementRef,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Umzugsdateien } from './umzugsdateien';
import { Umzugsvorschau } from './umzugsvorschau';

type Durchgang = components['schemas']['Durchgang'];

const TAKT = 2_000;
/** Bis am Gerät die Schreibrechte eingestellt sind. */
const TAKT_GERAET = 10_000;

const UEBERSCHRIFTEN: Record<Durchgang['phase'], Schluessel> = {
  VORBEREITUNG: 'umsortierung.vorschau',
  VORSCHAU: 'umsortierung.vorschau',
  LAEUFT: 'umsortierung.laeuft',
  FERTIG: 'umsortierung.fertig',
  NIMMT_ZURUECK: 'umsortierung.nimmtZurueck',
  ZURUECKGENOMMEN: 'umsortierung.zurueckgenommen',
};

/** Vorhandene Dokumente ziehen nach einer Vorschau in die eigene Ablage um. Nur für den Verwalter. */
@Component({
  selector: 'app-umsortieren',
  imports: [Knopf, NgTemplateOutlet, RouterLink, Seite, Umzugsdateien, Umzugsvorschau],
  templateUrl: './umsortieren.html',
  styleUrl: './umsortieren.css',
})
export class Umsortieren {
  private readonly texte = inject(Texte);
  private readonly aenderung = inject(Aenderung);
  protected readonly t = this.texte.t;
  protected readonly zeitpunkt = this.texte.zeitpunkt;
  protected readonly fehlertext = fehlertext;
  protected readonly ueberschriften = UEBERSCHRIFTEN;

  protected readonly geladen = lies('/api/umsortierung');
  protected readonly lage = computed(() =>
    this.geladen.hasValue() ? this.geladen.value() : undefined,
  );
  protected readonly arbeitet = computed(() =>
    ['VORBEREITUNG', 'LAEUFT', 'NIMMT_ZURUECK'].includes(this.lage()?.aktuell?.phase ?? ''),
  );
  protected readonly fortschritt = computed(() => {
    const durchgang = this.lage()?.aktuell;
    if (durchgang?.phase === 'LAEUFT') {
      const erledigt = durchgang.verschoben + durchgang.geblieben;
      return { erledigt, gesamt: erledigt + durchgang.offen };
    }
    if (durchgang?.phase === 'NIMMT_ZURUECK') {
      const erledigt = durchgang.zurueckgelegt + durchgang.nichtZurueck;
      return { erledigt, gesamt: erledigt + durchgang.verschoben };
    }
    return undefined;
  });

  protected readonly beschaeftigt = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  /** Id des Durchgangs, nach dessen Freigabe oder Rücknahme gerade gefragt wird. */
  protected readonly gefragt = signal('');
  /** Id des Durchgangs, von dem zu sehen ist, was geblieben ist. */
  protected readonly gezeigt = signal('');
  private readonly status = viewChild<ElementRef<HTMLElement>>('status');
  private readonly frage = viewChild<ElementRef<HTMLElement>>('frage');

  constructor() {
    effect((aufraeumen) => {
      const lage = this.lage();
      if (!lage || this.geladen.isLoading()) {
        return;
      }
      const laeuft = this.arbeitet() && !lage.aktuell?.angehalten;
      if (laeuft || (lage.eingestellt && !lage.beschreibbar)) {
        const uhr = setTimeout(() => this.geladen.reload(), laeuft ? TAKT : TAKT_GERAET);
        aufraeumen(() => clearTimeout(uhr));
      }
    });
    effect(() => {
      const frage = this.frage()?.nativeElement;
      frage?.focus({ preventScroll: true });
      // Samt den Knöpfen darunter, am Handy liegen sie sonst hinter der Leiste.
      frage?.parentElement?.scrollIntoView?.({ block: 'center' });
    });
  }

  protected ladeNeu() {
    this.gefragt.set('');
    this.geladen.reload();
  }

  protected brichAb() {
    this.gefragt.set('');
    this.status()?.nativeElement.focus();
  }

  protected zeige({ id }: Durchgang) {
    this.gezeigt.update((bisher) => (bisher === id ? '' : id));
  }

  protected beginne() {
    return this.versuche(() => this.aenderung.sende('post', '/api/umsortierung', {}));
  }

  protected verwirf() {
    return this.versuche(
      () => this.aenderung.sende('delete', '/api/umsortierung', {}),
      angabe('umsortierung.verworfen'),
    );
  }

  protected gibFrei({ id, offen }: Durchgang) {
    return this.versuche(
      () =>
        this.aenderung.sende('post', '/api/umsortierung/{durchgang}/freigabe', {
          pfad: { durchgang: id },
          inhalt: { dateien: offen },
        }),
      angabe('umsortierung.freigegeben'),
    );
  }

  protected halteAn() {
    return this.versuche(() => this.aenderung.sende('post', '/api/umsortierung/anhalten', {}));
  }

  protected setzeFort() {
    return this.versuche(() => this.aenderung.sende('post', '/api/umsortierung/fortsetzen', {}));
  }

  protected nimmZurueck({ id }: Durchgang) {
    return this.versuche(
      () =>
        this.aenderung.sende('post', '/api/umsortierung/{durchgang}/ruecknahme', {
          pfad: { durchgang: id },
        }),
      angabe('umsortierung.wirdZurueckgenommen'),
    );
  }

  private async versuche(arbeit: () => Promise<unknown>, erfolg?: Angabe) {
    if (this.beschaeftigt()) {
      return;
    }
    this.beschaeftigt.set(true);
    try {
      await arbeit();
      this.meldung.set(erfolg);
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.beschaeftigt.set(false);
      this.gezeigt.set('');
      this.ladeNeu();
      // Der Knopf, der gerade den Fokus hatte, verschwindet meist.
      this.status()?.nativeElement.focus();
    }
  }
}
