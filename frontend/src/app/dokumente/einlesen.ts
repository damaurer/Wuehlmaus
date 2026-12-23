import { Component, ElementRef, computed, effect, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { zeitpunkt } from '../anmeldung/zeitpunkt';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { AngabenFormular } from './angaben-formular';
import { beobachteEinlesestand } from './einlesestand';

type Eintrag = components['schemas']['Gescheitert'];

const JE_TEIL = 50;

const GRUENDE: Record<Eintrag['grund'], string> = {
  PASSWORT:
    'Mit einem Passwort geschützt. Lege eine Fassung ohne Passwort daneben, dann liest die Wühlmaus sie von selbst.',
  BESCHAEDIGT: 'Die Datei ist beschädigt.',
  UNBEKANNT: 'Aus diesem Format kann die Wühlmaus keinen Text lesen.',
  ZU_GROSS: 'Die Datei ist zu groß, um ihren Text zu lesen.',
  ABGEBROCHEN: 'Das Lesen hat zu lange gedauert oder zu viel Arbeitsspeicher gebraucht.',
  OHNE_TEXT: 'Darin steht kein Text, den die Wühlmaus erkennt. Handschrift liest sie nicht.',
  NICHT_GEHOLT:
    'Die Datei ließ sich auch nach mehreren Versuchen nicht öffnen. Prüfe, ob die Wühlmaus sie lesen darf.',
  NICHT_ABGELESEN: 'Die Texterkennung ist auch nach mehreren Versuchen gescheitert.',
  DATEI_FEHLT:
    'Die Datei ist verschwunden, bevor sie gelesen war. Liegt sie wieder an ihrem Platz, geht es von selbst weiter.',
};

/** Wie weit das Einlesen ist, und alles, was sich nicht lesen ließ. */
@Component({
  selector: 'app-einlesen',
  imports: [AngabenFormular, Knopf, RouterLink, Seite],
  templateUrl: './einlesen.html',
  styleUrl: './einlesen.css',
})
export class Einlesen {
  private readonly aenderung = inject(Aenderung);
  private readonly ueberschrift = viewChild<ElementRef<HTMLElement>>('ueberschrift');

  protected readonly gruende = GRUENDE;
  protected readonly fehlertext = fehlertext;
  protected readonly zeitpunkt = zeitpunkt;

  protected readonly stand = beobachteEinlesestand();
  protected readonly teil = signal(1);
  protected readonly liste = lies('/api/einlesen/gescheitert', () => ({
    suche: { seite: this.teil() - 1 },
  }));
  protected readonly teile = computed(() =>
    this.liste.hasValue() ? Math.ceil(this.liste.value().gesamt / JE_TEIL) : 1,
  );

  protected readonly zaehler = computed(() => {
    if (!this.stand.hasValue()) {
      return [];
    }
    const { gefunden, gelesen, wartend, gescheitert, vonHand } = this.stand.value();
    return [
      { name: 'Gefunden', anzahl: gefunden },
      { name: 'Gelesen', anzahl: gelesen },
      { name: 'Wartend', anzahl: wartend },
      { name: 'Gescheitert', anzahl: gescheitert },
      ...(vonHand ? [{ name: 'Von Hand ergänzt', anzahl: vonHand }] : []),
    ].map(({ name, anzahl }) => ({ name, anzahl: anzahl.toLocaleString('de-DE') }));
  });

  /** Id des Eintrags, dessen Formular offen ist. */
  protected readonly offen = signal('');
  /** Id des Eintrags, der gerade einen neuen Versuch bekommt. */
  protected readonly inArbeit = signal('');
  protected readonly meldung = signal('');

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
    this.meldung.set('');
    this.offen.update((bisher) => (bisher === id ? '' : id));
  }

  protected blaettere(schritt: number) {
    this.meldung.set('');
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
      this.fertig(`„${titel}“ wird noch einmal gelesen. Klappt es nicht, steht es wieder hier.`);
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.inArbeit.set('');
    }
  }

  protected fertig(meldung: string) {
    this.offen.set('');
    this.meldung.set(meldung);
    this.liste.reload();
    this.stand.reload();
    // Der Knopf, der gerade den Fokus hatte, verschwindet mit dem Eintrag.
    this.ueberschrift()?.nativeElement.focus();
  }
}
