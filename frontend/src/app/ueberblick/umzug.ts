import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { ARTEN } from '../einstellungen/angabenarten';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Empfaengerkarte } from './empfaengerkarte';
import { Umzugsangaben } from './umzugsangaben';

type Empfaenger = components['schemas']['Mitteilungsempfaenger'];
type Stand = Empfaenger['stand'];

/** Wer von einer neuen Anschrift oder Bankverbindung erfahren muss, warum, und wer schon Bescheid weiß. */
@Component({
  selector: 'app-umzug',
  imports: [Empfaengerkarte, Knopf, RouterLink, Seite, Umzugsangaben],
  templateUrl: './umzug.html',
  styleUrls: ['./ueberblick.css', './umzug.css'],
})
export class Umzug {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly injector = inject(Injector);
  private readonly aenderung = inject(Aenderung);

  protected readonly fehlertext = fehlertext;
  protected readonly arten = ARTEN;
  protected readonly liste = lies('/api/mitteilungen');
  private readonly empfaenger = computed(() =>
    this.liste.hasValue() ? this.liste.value().empfaenger : [],
  );
  protected readonly offene = computed(() =>
    this.empfaenger().filter(({ stand, sicher }) => stand === 'OFFEN' && sicher),
  );
  protected readonly vermutete = computed(() =>
    this.empfaenger().filter(({ stand, sicher }) => stand === 'OFFEN' && !sicher),
  );
  protected readonly verschickte = computed(() => this.mit('VERSCHICKT'));
  protected readonly erledigte = computed(() => this.mit('ERLEDIGT'));
  protected readonly unnoetige = computed(() => this.mit('NICHT_NOETIG'));

  /** Alle neuen Werte stehen in „Meine Angaben“. */
  protected readonly eingetragen = computed(
    () => this.liste.hasValue() && this.liste.value().angaben.every((eine) => eine.eingetragen),
  );

  protected readonly bearbeitet = signal(false);
  protected readonly beendenOffen = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly laeuft = signal(false);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');

  private mit(gesucht: Stand) {
    return this.empfaenger().filter(({ stand }) => stand === gesucht);
  }

  protected setze({ schluessel, name }: Empfaenger, stand: Stand) {
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/mitteilungen/stand', {
          inhalt: { empfaenger: schluessel, stand },
        }),
      this.zum(stand, name),
    );
  }

  private zum(stand: Stand, name: string): Angabe {
    switch (stand) {
      case 'OFFEN':
        return angabe('umzug.gemeldet.OFFEN', { name });
      case 'VERSCHICKT':
        return angabe('umzug.gemeldet.VERSCHICKT', { name });
      case 'ERLEDIGT':
        return angabe('umzug.gemeldet.ERLEDIGT', { name });
      case 'NICHT_NOETIG':
        return angabe('umzug.gemeldet.NICHT_NOETIG', { name });
    }
  }

  protected uebernimm() {
    return this.sende(
      () => this.aenderung.sende('post', '/api/mitteilungen/angaben', {}),
      angabe('umzug.angaben.gemeldet'),
    );
  }

  protected beende() {
    return this.sende(async () => {
      await this.aenderung.sende('delete', '/api/mitteilungen', {});
      this.beendenOffen.set(false);
      this.bearbeitet.set(false);
    }, angabe('umzug.beendet'));
  }

  protected gespeichert() {
    this.bearbeitet.set(false);
    this.fehler.set(undefined);
    this.melde(angabe('allgemein.gespeichert'));
  }

  private async sende(aufruf: () => Promise<unknown>, meldung: Angabe) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    try {
      await aufruf();
      this.melde(meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  private melde(meldung: Angabe) {
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich. Leer nimmt die Meldung keinen an.
    afterNextRender(() => this.gemeldet()?.nativeElement.focus(), { injector: this.injector });
    this.liste.reload();
  }
}
