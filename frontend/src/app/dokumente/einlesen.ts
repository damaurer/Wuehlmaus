import { Component, ElementRef, computed, effect, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { AngabenFormular } from './angaben-formular';
import { beobachteEinlesestand } from './einlesestand';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Eintrag = components['schemas']['Gescheitert'];

const JE_TEIL = 50;

const GRUENDE: Record<Eintrag['grund'], Schluessel> = {
  PASSWORT: 'einlesen.grund.passwort',
  BESCHAEDIGT: 'einlesen.grund.beschaedigt',
  UNBEKANNT: 'einlesen.grund.unbekannt',
  ZU_GROSS: 'einlesen.grund.zuGross',
  ABGEBROCHEN: 'einlesen.grund.abgebrochen',
  OHNE_TEXT: 'einlesen.grund.ohneText',
  NICHT_GEHOLT: 'einlesen.grund.nichtGeholt',
  NICHT_ABGELESEN: 'einlesen.grund.nichtAbgelesen',
  DATEI_FEHLT: 'einlesen.grund.dateiFehlt',
};

/** Wie weit das Einlesen ist, und alles, was sich nicht lesen ließ. */
@Component({
  selector: 'app-einlesen',
  imports: [AngabenFormular, Knopf, RouterLink, Seite],
  templateUrl: './einlesen.html',
  styleUrl: './einlesen.css',
})
export class Einlesen {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly anmeldung = inject(Anmeldung);
  private readonly aenderung = inject(Aenderung);
  private readonly ueberschrift = viewChild<ElementRef<HTMLElement>>('ueberschrift');

  protected readonly gruende = GRUENDE;
  protected readonly fehlertext = fehlertext;
  protected readonly zeitpunkt = this.texte.zeitpunkt;
  protected readonly zahl = this.texte.zahl;

  protected readonly stand = beobachteEinlesestand();
  protected readonly teil = signal(1);
  protected readonly liste = lies('/api/einlesen/gescheitert', () => ({
    suche: { seite: this.teil() - 1 },
  }));
  protected readonly teile = computed(() =>
    this.liste.hasValue() ? Math.ceil(this.liste.value().gesamt / JE_TEIL) : 1,
  );

  protected readonly zaehler = computed((): { name: Schluessel; anzahl: number }[] => {
    if (!this.stand.hasValue()) {
      return [];
    }
    const { gefunden, gelesen, wartend, gescheitert, vonHand } = this.stand.value();
    return [
      { name: 'einlesen.gefunden', anzahl: gefunden },
      { name: 'einlesen.gelesen', anzahl: gelesen },
      { name: 'einlesen.wartend', anzahl: wartend },
      { name: 'einlesen.gescheitert', anzahl: gescheitert },
      ...(vonHand ? [{ name: 'einlesen.vonHand' as const, anzahl: vonHand }] : []),
    ];
  });

  /** Id des Eintrags, dessen Formular offen ist. */
  protected readonly offen = signal('');
  /** Id des Eintrags, der gerade einen neuen Versuch bekommt. */
  protected readonly inArbeit = signal('');
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  constructor() {
    let vorher: string | undefined;
    effect(() => {
      // Ändert sich ein Zähler, hat sich vielleicht auch die Liste geändert.
      const jetzt = this.stand.hasValue() ? JSON.stringify(this.stand.value()) : vorher;
      if (vorher !== undefined && jetzt !== vorher) {
        this.liste.reload();
      }
      vorher = jetzt;
    });
    effect(() => {
      // Der letzte Teil kann inzwischen leer sein.
      if (this.teil() > Math.max(1, this.teile())) {
        this.teil.set(Math.max(1, this.teile()));
      }
    });
  }

  protected oeffne(id: string) {
    this.meldung.set(undefined);
    this.offen.update((bisher) => (bisher === id ? '' : id));
  }

  protected blaettere(schritt: number) {
    this.meldung.set(undefined);
    this.teil.update((teil) => teil + schritt);
    this.ueberschrift()?.nativeElement.focus();
  }

  protected async versucheErneut({ id, titel }: Eintrag) {
    if (this.inArbeit()) {
      return;
    }
    this.inArbeit.set(id);
    try {
      await this.aenderung.sende('post', '/api/einlesen/gescheitert/{id}/versuch', {
        pfad: { id },
      });
      this.fertig(angabe('einlesen.wirdNochEinmalGelesen', { titel }));
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.inArbeit.set('');
    }
  }

  protected ergaenzt(titel: string) {
    this.fertig(angabe('einlesen.ergaenzt', { titel }));
  }

  private fertig(meldung: Angabe) {
    this.offen.set('');
    this.meldung.set(meldung);
    this.liste.reload();
    this.stand.reload();
    // Der Knopf, der gerade den Fokus hatte, verschwindet mit dem Eintrag.
    this.ueberschrift()?.nativeElement.focus();
  }
}
