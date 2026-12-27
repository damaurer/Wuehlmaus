import { DOCUMENT, Injectable, computed, inject, signal } from '@angular/core';
import { IntlMessageFormat } from 'intl-messageformat';
import deutsch from '../../sprachen/de.json';
import {
  DEUTSCH,
  SPRACHEN,
  type Schluessel,
  type Sprache,
  type Uebersetzung,
} from '../../sprachen/sprachen';

/** Werte für die Platzhalter. Jeder Eintrag einer Liste steht in einer eigenen Zeile. */
type Wert = string | number | Angabe | readonly (string | Angabe)[];
type Werte = Readonly<Record<string, Wert>>;

/** Ein Text, bevor feststeht, in welcher Sprache er erscheint. So kommt er auch aus dem Backend. */
export interface Angabe {
  readonly schluessel: string;
  readonly werte?: Readonly<Record<string, unknown>>;
}

/** Für Texte, die in einem Signal stehen: Dort wechseln sie die Sprache mit. */
export function angabe(schluessel: Schluessel, werte?: Werte): Angabe {
  return { schluessel, werte };
}

const ZEITPUNKT: Intl.DateTimeFormatOptions = { dateStyle: 'long', timeStyle: 'short' };
const TAG: Intl.DateTimeFormatOptions = { dateStyle: 'long' };

/** Trennt in `teile` das Davor vom Danach und kommt in keinem Text vor. */
const FUGE = '\uE000';

/** Hält eingesetzte Namen und Zahlen beisammen, wo der Satz von rechts nach links läuft. */
const bette = (text: string) => `\u2068${text}\u2069`;

interface Fassung {
  readonly sprache: Sprache;
  readonly texte: Uebersetzung;
}

/** Bildet aus Schlüsseln und Werten die Texte in der Sprache der Person. */
@Injectable({ providedIn: 'root' })
export class Texte {
  private readonly dokument = inject(DOCUMENT);

  private readonly fassung = signal<Fassung>({ sprache: DEUTSCH, texte: deutsch });
  readonly sprache = computed(() => this.fassung().sprache);
  /** Alle Sprachen, die zur Wahl stehen. */
  readonly angebot = signal(SPRACHEN);

  private readonly formate = new Map<Uebersetzung, Map<string, IntlMessageFormat>>();
  private gewuenscht = 0;

  /** Text zu einem Schlüssel oder einer Angabe. Ohne Angabe leer. */
  readonly t = (text: Schluessel | Angabe | null | undefined, werte?: Werte): string => {
    if (!text) {
      return '';
    }
    return typeof text === 'string'
      ? this.bilde(text, werte)
      : this.bilde(text.schluessel, text.werte);
  };

  /** Was vor und nach einem Platzhalter steht, an dessen Stelle die Ansicht ein Element setzt. */
  readonly teile = (schluessel: Schluessel, platzhalter: string, werte?: Werte) => {
    const [davor, danach = ''] = this.t(schluessel, { ...werte, [platzhalter]: FUGE }).split(FUGE);
    return { davor, danach };
  };

  /** Zeitangabe des Backends in der Uhrzeit dieses Geräts. */
  readonly zeitpunkt = (zeit: string) => this.datum(ZEITPUNKT).format(new Date(zeit));

  /** Nur der Tag, an diesem Gerät. */
  readonly tag = (zeit: string) => this.datum(TAG).format(new Date(zeit));

  /** Ein Datum ohne Uhrzeit, etwa das eines Briefs. Es ist in jeder Zeitzone derselbe Tag. */
  readonly kalendertag = (datum: string) =>
    this.datum({ ...TAG, timeZone: 'UTC' }).format(new Date(datum));

  /** Ein Monat wie „2026-12“. */
  readonly monat = (monat: string) =>
    this.datum({ month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${monat}-01`));

  readonly wochentag = (datum: string, laenge: 'short' | 'long') =>
    this.datum({ weekday: laenge, timeZone: 'UTC' }).format(new Date(datum));

  /** Ein Tag, der jedes Jahr wiederkommt. */
  readonly jahrestag = (monat: number, tag: number) =>
    this.datum({ day: 'numeric', month: 'long', timeZone: 'UTC' }).format(
      // In einem Schaltjahr gibt es jeden Tag.
      new Date(Date.UTC(2024, monat - 1, tag)),
    );

  readonly euro = (betrag: number) => this.zahl(betrag, { style: 'currency', currency: 'EUR' });

  readonly zahl = (wert: number, angaben?: Intl.NumberFormatOptions) =>
    new Intl.NumberFormat(regeln(this.sprache()), angaben).format(wert);

  /** Wie groß eine Datei ist, in der größten passenden Einheit. */
  readonly groesse = (bytes: number) => {
    if (bytes < 1000) {
      return this.t('dokument.groesse.byte', { wert: bytes });
    }
    const [wert, text] =
      bytes < 1e6
        ? ([bytes / 1e3, 'dokument.groesse.kb'] as const)
        : ([bytes / 1e6, 'dokument.groesse.mb'] as const);
    return this.t(text, { wert: this.zahl(wert, { maximumFractionDigits: wert < 10 ? 1 : 0 }) });
  };

  readonly aufzaehlung = (
    namen: readonly string[],
    type: 'conjunction' | 'disjunction' = 'conjunction',
  ) => new Intl.ListFormat(regeln(this.sprache()), { type }).format(namen);

  /**
   * Wechselt zur ersten dieser Sprachen, die es gibt, sonst zu der des Browsers. Lässt sie sich nicht laden,
   * bleibt es bei Deutsch.
   */
  async wechsle(...wuensche: (string | null | undefined)[]) {
    const auftrag = ++this.gewuenscht;
    const sprache = await this.waehle(wuensche);
    let fassung: Fassung = { sprache: DEUTSCH, texte: deutsch };
    if (sprache !== DEUTSCH) {
      try {
        fassung = { sprache, texte: (await sprache.laden()).default };
      } catch (fehler) {
        console.error(fehler);
      }
    }
    // Vielleicht hat die Person inzwischen eine andere gewählt.
    if (auftrag === this.gewuenscht) {
      this.fassung.set(fassung);
      this.dokument.documentElement.lang = fassung.sprache.code;
      this.dokument.documentElement.dir = fassung.sprache.richtung ?? 'ltr';
    }
  }

  private async waehle(wuensche: (string | null | undefined)[]) {
    const browser = this.dokument.defaultView?.navigator.languages ?? [];
    if (browser.some(istProbe) && this.angebot() === SPRACHEN) {
      const { PROBESPRACHEN } = await import('../../sprachen/probesprachen');
      this.angebot.set([...SPRACHEN, ...PROBESPRACHEN]);
    }
    for (const code of [...wuensche, ...browser]) {
      const sprache = code && finde(code, this.angebot());
      if (sprache) {
        return sprache;
      }
    }
    return DEUTSCH;
  }

  private datum(angaben: Intl.DateTimeFormatOptions) {
    return new Intl.DateTimeFormat(regeln(this.sprache()), angaben);
  }

  /** Fehlt der Text in dieser Sprache oder ist er unbrauchbar, erscheint der deutsche. */
  private bilde(schluessel: string, werte: Readonly<Record<string, unknown>> = {}): string {
    const { sprache, texte } = this.fassung();
    const eingesetzt = Object.fromEntries(
      Object.entries(werte).map(([name, wert]) => [name, this.setzeEin(wert, sprache)]),
    );
    return (
      this.versuche(schluessel, texte, sprache, eingesetzt) ??
      this.versuche(schluessel, deutsch, DEUTSCH, eingesetzt) ??
      schluessel
    );
  }

  private versuche(
    schluessel: string,
    texte: Uebersetzung,
    sprache: Sprache,
    werte: Record<string, string | number>,
  ) {
    const muster = texte[schluessel as Schluessel];
    if (!muster) {
      return undefined;
    }
    let formate = this.formate.get(texte);
    if (!formate) {
      this.formate.set(texte, (formate = new Map()));
    }
    try {
      let format = formate.get(schluessel);
      if (!format) {
        format = new IntlMessageFormat(muster, regeln(sprache), undefined, { ignoreTag: true });
        formate.set(schluessel, format);
      }
      return format.format(werte) as string;
    } catch (fehler) {
      console.error(schluessel, fehler);
      return undefined;
    }
  }

  private setzeEin(wert: unknown, sprache: Sprache): string | number {
    if (typeof wert === 'number') {
      return wert;
    }
    if (Array.isArray(wert)) {
      return wert.map((zeile) => this.setzeEin(zeile, sprache)).join('\n');
    }
    if (typeof wert === 'object' && wert && 'schluessel' in wert) {
      return this.t(wert as Angabe);
    }
    return sprache.richtung && wert !== FUGE ? bette(String(wert)) : String(wert);
  }
}

/** Nach diesen Regeln erscheinen Zahlen und Daten. Die Ziffern sind in jeder Sprache dieselben. */
function regeln({ code }: Sprache) {
  return `${code === 'de' ? 'de-DE' : code}-u-ca-gregory-nu-latn`;
}

const istProbe = (code: string) => /-X[AB]$/.test(code);

/** Erst genau diese, dann dieselbe Sprache eines anderen Landes. */
export function finde(code: string, angebot: readonly Sprache[]) {
  const kurz = (name: string) => name.toLowerCase().split('-')[0];
  const passt = (gleich: (a: string, b: string) => boolean) =>
    angebot.find((sprache) => [sprache.code, ...(sprache.auch ?? [])].some((c) => gleich(c, code)));
  return (
    passt((a, b) => a.toLowerCase() === b.toLowerCase()) ??
    // Eine Probesprache steht nur für sich selbst.
    passt((a, b) => ![a, b].some(istProbe) && kurz(a) === kurz(b))
  );
}
