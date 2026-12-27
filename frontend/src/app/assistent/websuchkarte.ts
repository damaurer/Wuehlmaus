import { Component, computed, effect, inject, input, linkedSignal, signal } from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte } from '../sprache/texte';

type Karte = components['schemas']['Websuchkarte'];
type Fund = components['schemas']['Persoenliches'];
type Treffer = components['schemas']['Webtreffer'];

/** So lange wartet die Prüfung, bis niemand mehr tippt. */
const TIPPPAUSE = 400;

let anzahl = 0;

/** Wie das Backend: in einer Zeile. Darauf beziehen sich die Stellen der Funde. */
function einzeilig(text: string) {
  return text.replace(/[\p{Cc}\s]+/gu, ' ').trim();
}

/**
 * Der Suchtext für das Web, bevor er das Haus verlässt. Er lässt sich ändern, und was darin persönlich aussieht, geht
 * nur mit, wenn die Person es eigens erlaubt. Das prüft das Backend beim Suchen noch einmal.
 */
@Component({
  selector: 'app-websuchkarte',
  imports: [Knopf],
  templateUrl: './websuchkarte.html',
  styleUrl: './websuchkarte.css',
})
export class Websuchkarte {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly karte = input.required<Karte>();

  protected readonly id = `websuche-${++anzahl}`;
  protected readonly hoechstens = 200;
  protected readonly eingabe = linkedSignal(() => this.karte().suchtext);
  private readonly text = computed(() => einzeilig(this.eingabe()));

  /** Zu welchem Text die Funde gehören. */
  private readonly geprueft = linkedSignal<Karte, { text: string; funde: Fund[] }>({
    source: this.karte,
    computation: ({ suchtext, persoenliches }, vorher) =>
      vorher && vorher.source.suchtext === suchtext
        ? vorher.value
        : { text: suchtext, funde: persoenliches },
  });
  protected readonly istGeprueft = computed(() => this.geprueft().text === this.text());

  protected readonly prueft = computed(() => this.text() !== '' && !this.istGeprueft());

  /** Abschnitte des Suchtexts, abwechselnd unauffällig und auffällig. */
  protected readonly abschnitte = computed(() => {
    const { text, funde } = this.geprueft();
    if (!this.istGeprueft() || !funde.length) {
      return [];
    }
    let ab = 0;
    const abschnitte: { text: string; fund?: Fund }[] = [];
    for (const fund of funde) {
      abschnitte.push(
        { text: text.slice(ab, fund.anfang) },
        { text: text.slice(fund.anfang, fund.ende), fund },
      );
      ab = fund.ende;
    }
    return [...abschnitte, { text: text.slice(ab) }];
  });
  /** Jede auffällige Stelle einmal, auch wenn sie mehrmals dasteht. */
  protected readonly funde = computed(() => {
    const stellen = this.abschnitte().flatMap(({ text, fund }) => (fund ? [{ text, fund }] : []));
    return stellen.filter(({ text }, nr) => stellen.findIndex((s) => s.text === text) === nr);
  });

  protected readonly erlaubt = signal<ReadonlySet<string>>(new Set());
  protected readonly allesErlaubt = computed(() =>
    this.funde().every(({ text }) => this.erlaubt().has(text)),
  );
  protected readonly kannSuchen = computed(
    () => this.text() !== '' && this.istGeprueft() && this.allesErlaubt() && !this.sucht(),
  );

  protected readonly sucht = signal(false);
  protected readonly treffer = signal<Treffer[] | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly nichtGeprueft = signal(false);

  protected readonly gesucht = computed(() => {
    const am = this.karte().gesuchtAm;
    return am && this.t('websuche.karte.gesucht', { zeitpunkt: this.texte.zeitpunkt(am) });
  });

  protected rechner(adresse: string) {
    return new URL(adresse).host;
  }

  constructor() {
    effect((beimEnde) => {
      const text = this.text();
      if (this.prueft()) {
        const warten = setTimeout(() => this.pruefe(text), TIPPPAUSE);
        beimEnde(() => clearTimeout(warten));
      }
    });
  }

  protected tippe(ereignis: Event) {
    this.eingabe.set((ereignis.target as HTMLTextAreaElement).value);
    this.fehler.set(undefined);
    this.nichtGeprueft.set(false);
  }

  /** Ein Suchtext hat nur eine Zeile. */
  protected eingabetaste(ereignis: Event) {
    if (!(ereignis as KeyboardEvent).isComposing) {
      ereignis.preventDefault();
      void this.suche();
    }
  }

  protected erlaube(stelle: string, ereignis: Event) {
    const erlaubt = new Set(this.erlaubt());
    if ((ereignis.target as HTMLInputElement).checked) {
      erlaubt.add(stelle);
    } else {
      erlaubt.delete(stelle);
    }
    this.erlaubt.set(erlaubt);
  }

  protected async pruefe(text = this.text()) {
    this.nichtGeprueft.set(false);
    try {
      const funde = await this.aenderung.sende('post', '/api/websuche/pruefung', {
        inhalt: { text },
      });
      if (text === this.text()) {
        this.geprueft.set({ text, funde });
      }
    } catch {
      this.nichtGeprueft.set(text === this.text());
    }
  }

  protected async suche() {
    if (!this.kannSuchen()) {
      return;
    }
    const text = this.text();
    this.sucht.set(true);
    this.fehler.set(undefined);
    this.treffer.set(undefined);
    try {
      this.treffer.set(
        await this.aenderung.sende('post', '/api/websuche/karten/{id}/suche', {
          pfad: { id: this.karte().id },
          inhalt: { text, zugelassen: this.funde().map((fund) => fund.text) },
        }),
      );
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      // Vielleicht ist seit der letzten Prüfung etwas dazugekommen.
      void this.pruefe(text);
    } finally {
      this.sucht.set(false);
    }
  }
}
