import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  ElementRef,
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
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import type { Schluessel } from '../../sprachen/sprachen';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Stand = components['schemas']['Angabenstand'];
type Art = Stand['art'];
type Stammdatum = components['schemas']['Stammdatum'];
type Vorschlag = components['schemas']['Angabenvorschlag'];

const ARTEN: Record<Art, Schluessel> = {
  ANSCHRIFT: 'fakt.art.anschrift',
  GEBURTSDATUM: 'fakt.art.geburtsdatum',
  GEBURTSORT: 'stammdaten.art.geburtsort',
  TELEFON: 'stammdaten.art.telefon',
  EMAIL: 'stammdaten.art.email',
  IBAN: 'fakt.art.iban',
  STEUER_ID: 'fakt.art.steuerId',
  STEUERNUMMER: 'fakt.art.steuernummer',
  SOZIALVERSICHERUNGSNUMMER: 'stammdaten.art.sozialversicherungsnummer',
  KRANKENVERSICHERTENNUMMER: 'stammdaten.art.krankenversichertennummer',
  AUSWEISNUMMER: 'stammdaten.art.ausweisnummer',
};

/** Diese gelten von Geburt an. Ein anderer Wert ist eine Berichtigung und braucht keinen Tag. */
const BLEIBT_GLEICH: readonly Art[] = [
  'GEBURTSDATUM',
  'GEBURTSORT',
  'STEUER_ID',
  'SOZIALVERSICHERUNGSNUMMER',
];

/** Die eigenen festen Angaben: was aus Dokumenten vorgeschlagen wird, was gilt und was früher galt. */
@Component({
  selector: 'app-angaben',
  imports: [Eingabe, Formular, Knopf, NgTemplateOutlet, RouterLink, Seite],
  templateUrl: './angaben.html',
  styleUrls: ['../ueberblick/ueberblick.css', './angaben.css'],
})
export class Angaben {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly injector = inject(Injector);
  private readonly aenderung = inject(Aenderung);

  protected readonly fehlertext = fehlertext;
  protected readonly daten = lies('/api/stammdaten');
  protected readonly angaben = computed(() =>
    this.daten.hasValue() ? this.daten.value().angaben : [],
  );
  protected readonly vorschlaege = computed(() =>
    this.daten.hasValue() ? this.daten.value().vorschlaege : [],
  );

  /** Zu dieser Art ist gerade das Formular offen. */
  protected readonly offen = signal<Art | undefined>(undefined);
  /** Nach diesem Eintrag ist gefragt, ob er wirklich weg soll. */
  protected readonly gefragt = signal<string | undefined>(undefined);
  protected readonly laeuft = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');
  private readonly rueckfrage = viewChild<ElementRef<HTMLElement>>('rueckfrage');
  private readonly formular = viewChild('formular', { read: ElementRef<HTMLElement> });

  protected name(art: Art) {
    return this.t(ARTEN[art]);
  }

  protected mitGueltigAb(art: Art) {
    return !BLEIBT_GLEICH.includes(art);
  }

  protected hilfe(art: Art) {
    return art === 'ANSCHRIFT' ? this.t('stammdaten.hilfe.ANSCHRIFT') : '';
  }

  protected oeffne(art: Art) {
    this.gefragt.set(undefined);
    this.offen.set(art);
    this.fokussiere(() => this.formular()?.nativeElement.querySelector('input'));
  }

  protected frage(id: string) {
    this.offen.set(undefined);
    this.gefragt.set(id);
    this.fokussiere(() => this.rueckfrage()?.nativeElement);
  }

  protected brichAb(knopf: string) {
    this.offen.set(undefined);
    this.gefragt.set(undefined);
    this.fokussiere(() => document.getElementById(knopf));
  }

  protected readonly trageEin = async (werte: Record<string, string>) => {
    const art = this.offen()!;
    await this.aenderung.sende('post', '/api/stammdaten', {
      inhalt: {
        art,
        wert: werte['wert'],
        gueltigAb: werte['gueltigAb'] || undefined,
        gueltigBis: werte['gueltigBis'] || undefined,
      },
    });
    this.fertig(angabe('stammdaten.gemeldet.eingetragen', { art: this.name(art) }));
  };

  protected entscheide({ art, fakt }: Vorschlag, uebernehmen: boolean) {
    const name = { art: this.name(art) };
    return this.sende(
      () =>
        this.aenderung.sende('post', '/api/stammdaten/vorschlaege', {
          inhalt: { art, fakt, uebernehmen },
        }),
      uebernehmen
        ? angabe('stammdaten.gemeldet.eingetragen', name)
        : angabe('stammdaten.gemeldet.abgelehnt', name),
    );
  }

  protected entferne(art: Art, { id }: Stammdatum) {
    return this.sende(
      () => this.aenderung.sende('delete', '/api/stammdaten/{id}', { pfad: { id } }),
      angabe('stammdaten.gemeldet.entfernt', { art: this.name(art) }),
    );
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
      this.fertig(meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  private fertig(meldung: Angabe) {
    this.offen.set(undefined);
    this.gefragt.set(undefined);
    this.fehler.set(undefined);
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
    this.fokussiere(() => this.gemeldet()?.nativeElement);
    this.daten.reload();
  }

  private fokussiere(ziel: () => HTMLElement | null | undefined) {
    afterNextRender(() => ziel()?.focus(), { injector: this.injector });
  }
}
