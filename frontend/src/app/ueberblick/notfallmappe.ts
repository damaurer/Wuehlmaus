import { NgTemplateOutlet } from '@angular/common';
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
import { besitzerVon, kurzbeschreibung } from '../dokumente/besitzer';
import { ortVon } from '../dokumente/original';
import { ARTEN } from '../einstellungen/angabenarten';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Notfallangaben } from './notfallangaben';
import { NOTFALLTHEMEN } from './notfallthemen';

type Eintrag = components['schemas']['Notfalleintrag'];

/** Der eigene Teil der Notfallmappe: was darin steht, was fehlt, und die Mappe selbst als PDF. */
@Component({
  selector: 'app-notfallmappe',
  imports: [Knopf, NgTemplateOutlet, Notfallangaben, RouterLink, Seite],
  templateUrl: './notfallmappe.html',
  styleUrls: ['./ueberblick.css', './notfallmappe.css'],
})
export class Notfallmappe {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly injector = inject(Injector);
  private readonly aenderung = inject(Aenderung);

  protected readonly fehlertext = fehlertext;
  protected readonly themen = NOTFALLTHEMEN;
  protected readonly arten = ARTEN;
  protected readonly ansicht = lies('/api/notfallmappe');

  private readonly eintraege = computed(() =>
    this.ansicht.hasValue() ? this.ansicht.value().mappe.themen.flatMap((t) => t.eintraege) : [],
  );
  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.ansicht.hasValue()) {
      return this.ansicht.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    return this.ansicht.value().mappe.eingerichtet
      ? angabe('notfall.stand', { anzahl: this.eintraege().length })
      : undefined;
  });
  protected readonly mitKopien = computed(() => this.eintraege().some(({ kopie }) => kopie));

  protected readonly bearbeitet = signal(false);
  protected readonly ausgeschlosseneOffen = signal(false);
  protected readonly aufloesenOffen = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');

  protected beschreibung({ dokument, name }: Eintrag) {
    return [
      dokument.titel === name ? undefined : dokument.titel,
      kurzbeschreibung(dokument, this.texte),
      besitzerVon(dokument, this.texte),
    ]
      .filter((teil) => teil)
      .join(' · ');
  }

  /** Ob die Angehörigen das Papier dort nicht sicher finden. */
  protected unbestaetigt({ dokument: { original } }: Eintrag) {
    return ['UNBEKANNT', 'VORGESCHLAGEN', 'ZUGEWIESEN'].includes(original.zustand);
  }

  protected ort({ dokument: { original } }: Eintrag): Angabe {
    switch (original.zustand) {
      case 'BESTAETIGT':
        return angabe('notfall.ort.bestaetigt', { ort: ortVon(original) });
      case 'VORGESCHLAGEN':
      case 'ZUGEWIESEN':
        return angabe('notfall.ort.vermutet', { ort: ortVon(original) });
      case 'NUR_DIGITAL':
        return angabe('notfall.ort.digital');
      case 'ENTLIEHEN':
        return angabe('notfall.ort.entliehen', { an: original.entliehenAn ?? '' });
      case 'VERNICHTET':
        return angabe('notfall.ort.vernichtet');
      case 'UNBEKANNT':
        return angabe('notfall.ort.unbekannt');
    }
  }

  protected nimmAuf({ name, dokument: { nummer }, thema, beschraenkt }: Eintrag) {
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/notfallmappe', {
          pfad: { nummer },
          inhalt: { wunsch: 'AUFNEHMEN', thema, kopie: false, beschraenktes: beschraenkt },
        }),
      angabe('notfall.gemeldet.aufgenommen', { titel: name }),
    );
  }

  protected schliesseAus({ name, dokument: { nummer } }: Eintrag) {
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/notfallmappe', {
          pfad: { nummer },
          inhalt: { wunsch: 'AUSSCHLIESSEN', kopie: false, beschraenktes: false },
        }),
      angabe('notfall.gemeldet.ausgeschlossen', { titel: name }),
    );
  }

  protected async setzeKopie(eintrag: Eintrag, feld: HTMLInputElement) {
    const { name, dokument, thema, beschraenkt } = eintrag;
    const kopie = feld.checked;
    const geklappt = await this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/notfallmappe', {
          pfad: { nummer: dokument.nummer },
          inhalt: { wunsch: 'AUFNEHMEN', thema, kopie, beschraenktes: beschraenkt },
        }),
      angabe(kopie ? 'notfall.gemeldet.kopie' : 'notfall.gemeldet.ohneKopie', { titel: name }),
      false,
    );
    if (!geklappt) {
      feld.checked = eintrag.kopie;
    }
  }

  protected loeseAuf() {
    return this.sende(async () => {
      await this.aenderung.sende('delete', '/api/notfallmappe', {});
      this.aufloesenOffen.set(false);
      this.bearbeitet.set(false);
    }, angabe('notfall.aufgeloest'));
  }

  protected gespeichert() {
    this.bearbeitet.set(false);
    this.fehler.set(undefined);
    this.melde(angabe('allgemein.gespeichert'), true);
  }

  private async sende(aufruf: () => Promise<unknown>, meldung: Angabe, fokus = true) {
    if (this.laeuft()) {
      return false;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    try {
      await aufruf();
      this.melde(meldung, fokus);
      return true;
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      return false;
    } finally {
      this.laeuft.set(false);
    }
  }

  private melde(meldung: Angabe, fokus: boolean) {
    this.meldung.set(meldung);
    if (fokus) {
      // Der Knopf, der gerade den Fokus hatte, verschwindet gleich. Leer nimmt die Meldung keinen an.
      afterNextRender(() => this.gemeldet()?.nativeElement.focus(), { injector: this.injector });
    }
    this.ansicht.reload();
  }
}
