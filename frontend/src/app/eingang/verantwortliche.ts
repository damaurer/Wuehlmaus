import { Component, type ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { ordnerpfad } from '../dokumente/einordnung';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { VerantwortlicheFormular } from './verantwortliche-formular';

type Regel = components['schemas']['Verantwortungsregel'];

interface Zeile {
  readonly id: string;
  readonly name: string;
  readonly regel: Regel;
  readonly ohneZugriff: string[];
  /** Was ohne eigene Regel gilt. Nur bei Ordnern. */
  readonly geerbt?: { readonly name: string; readonly regel: Regel };
}

const TEXTE = {
  ordner: {
    titel: 'verantwortung.ordner',
    erklaerung: 'verantwortung.ordner.erklaerung',
    waehlen: 'verantwortung.ordner.waehlen',
    leer: 'verantwortung.ordner.leer',
  },
  arten: {
    titel: 'verantwortung.arten',
    erklaerung: 'verantwortung.arten.erklaerung',
    waehlen: 'verantwortung.arten.waehlen',
    leer: 'verantwortung.arten.leer',
  },
} as const;

/** Wer sich um welche Ordner und Arten von Dokumenten kümmert. Gezeigt wird nur, wovon die Person wissen darf. */
@Component({
  selector: 'app-verantwortliche',
  imports: [Knopf, RouterLink, Seite, VerantwortlicheFormular],
  templateUrl: './verantwortliche.html',
  styleUrl: './verantwortliche.css',
})
export class Verantwortliche {
  private readonly texte = inject(Texte);
  private readonly anmeldung = inject(Anmeldung);
  protected readonly t = this.texte.t;
  protected readonly aufzaehlung = this.texte.aufzaehlung;
  protected readonly fehlertext = fehlertext;

  protected readonly liste = lies('/api/verantwortliche');
  private readonly personen = lies('/api/personen/namen');
  private readonly gruppen = lies('/api/gruppen/namen');

  /** Id des Ordners oder der Art, deren Formular offen ist. */
  protected readonly offen = signal('');
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');

  protected readonly stand = computed(
    () => this.meldung() ?? (this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined),
  );

  protected readonly abschnitte = computed(() => {
    if (!this.liste.hasValue()) {
      return [];
    }
    const { ordner, arten } = this.liste.value();
    return [
      this.abschnitt(
        'ordner',
        ordner.map(({ pfad, ...zeile }) => ({
          ...zeile,
          name: ordnerpfad(pfad, this.t),
          geerbt: this.geerbt(pfad, ordner),
        })),
        true,
      ),
      this.abschnitt(
        'arten',
        arten.map(({ art, ...zeile }) => ({ ...zeile, name: art })),
        this.anmeldung.person()?.rolle === 'VERWALTER',
      ),
    ];
  });

  private abschnitt(art: 'ordner' | 'arten', zeilen: Zeile[], aenderbar: boolean) {
    const ohneRegel = zeilen.filter(({ regel }) => !legtFest(regel));
    return {
      art,
      texte: TEXTE[art],
      aenderbar,
      mitRegel: zeilen.filter(({ regel }) => legtFest(regel)),
      ohneRegel,
      neue: ohneRegel.find(({ id }) => id === this.offen()),
    };
  }

  /** Die Regel des nächsten Ordners darüber, der eine hat. */
  private geerbt(pfad: string[], ordner: components['schemas']['Ordnerverantwortung'][]) {
    const [naechster] = ordner
      .filter(
        (eines) =>
          legtFest(eines.regel) &&
          eines.pfad.length < pfad.length &&
          eines.pfad.every((name, i) => name === pfad[i]),
      )
      .sort((a, b) => b.pfad.length - a.pfad.length);
    return naechster && { name: ordnerpfad(naechster.pfad, this.t), regel: naechster.regel };
  }

  protected namen({ personen, gruppen }: Regel) {
    const bekannte = [
      ...(this.personen.hasValue() ? this.personen.value() : []).filter(({ id }) =>
        personen.includes(id),
      ),
      ...(this.gruppen.hasValue() ? this.gruppen.value() : []).filter(({ id }) =>
        gruppen.includes(id),
      ),
    ];
    return this.aufzaehlung(bekannte.map(({ name }) => name));
  }

  protected oeffne(id: string) {
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    this.offen.set(id);
  }

  protected gespeichert() {
    this.oeffne('');
    this.meldung.set(angabe('verantwortung.gespeichert'));
    this.liste.reload();
    // Leer ist sie ausgeblendet und nimmt keinen Fokus an, der angetippte Knopf verschwindet.
    setTimeout(() => this.status().nativeElement.focus());
  }

  protected veraltet(grund: Angabe) {
    this.oeffne('');
    this.fehler.set(grund);
    this.liste.reload();
  }
}

function legtFest({ personen, gruppen }: Regel) {
  return personen.length + gruppen.length > 0;
}
