import {
  Component,
  ElementRef,
  afterRenderEffect,
  computed,
  inject,
  input,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Symbolbild } from '../bausteine/symbol';
import { Zwischenablage } from '../bausteine/zwischenablage';
import { type Fundstelle, type Marke, MarkierterText, artVon, markenAuf } from './fundstelle';
import { Rechnungsansicht } from './rechnungsansicht';
import { Texte } from '../sprache/texte';

const STUFEN = [100, 150, 200, 300];

/**
 * Zeigt ein Dokument Seite für Seite, als Bild mit auswählbarem Text oder nur als Text. Mit einer Frage
 * springt er zur besten Fundstelle und markiert sie.
 */
@Component({
  selector: 'app-betrachter',
  imports: [Knopf, MarkierterText, Rechnungsansicht, Symbolbild],
  templateUrl: './betrachter.html',
  styleUrl: './betrachter.css',
})
export class Betrachter {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly zahl = this.texte.zahl;
  private readonly zwischenablage = inject(Zwischenablage);

  readonly nummer = input.required<number>();
  readonly seiten = input.required<number>();
  readonly alsBild = input.required<boolean>();
  /** Dort stehen die Daten einer E-Rechnung. Diese Seite gibt es nur hier, nicht in der Datei. */
  readonly rechnungsseite = input<number>();
  readonly frage = input('');
  /** Statt einer Frage eine feste Stelle auf der Startseite. */
  readonly markiert = input<Marke>();
  /** Gilt, solange die Fundstellen noch nicht da sind oder es keine gibt. */
  readonly startseite = input(1);

  private readonly suche = lies('/api/suche/{nummer}', () =>
    this.frage() && !this.markiert()
      ? { pfad: { nummer: this.nummer() }, suche: { frage: this.frage() } }
      : undefined,
  );
  protected readonly fundstellen = computed<Fundstelle[]>(() => {
    const marke = this.markiert();
    return marke
      ? [{ seite: this.startseite(), ...marke, marken: [marke] }]
      : this.suche.hasValue()
        ? this.suche.value()
        : [];
  });
  protected readonly stelle = linkedSignal({ source: this.fundstellen, computation: () => 0 });

  protected readonly seite = linkedSignal(() =>
    this.begrenze(this.fundstellen().at(this.stelle())?.seite ?? this.startseite()),
  );
  /** Dazwischen steht das Eingabefeld. */
  protected readonly seitenfeld = computed(() =>
    this.texte.teile('betrachter.seite', 'seite', { seiten: this.seiten() }),
  );
  private readonly inhalt = lies('/api/dokumente/{nummer}/seiten/{nr}', () => ({
    pfad: { nummer: this.nummer(), nr: this.seite() },
  }));
  protected readonly text = computed(() =>
    this.inhalt.hasValue() ? this.inhalt.value() : undefined,
  );
  protected readonly textfehler = this.inhalt.error;
  protected readonly marken = computed(() => markenAuf(this.seite(), this.fundstellen()));

  protected readonly istRechnung = computed(() => this.seite() === this.rechnungsseite());
  protected readonly nurText = linkedSignal(() => !this.alsBild());
  protected readonly alsText = computed(() => this.nurText() || this.istRechnung());
  protected readonly stufen = STUFEN;
  protected readonly stufe = signal(0);
  protected readonly meldung = signal<Schluessel | undefined>(undefined);

  private readonly versuch = signal(0);
  /** Am Service Worker vorbei, wie alle Aufrufe der API. Ein neuer Versuch braucht eine neue Adresse. */
  protected readonly bildadresse = computed(
    () =>
      `/api/dokumente/${this.nummer()}/seiten/${this.seite()}/bild?ngsw-bypass&versuch=${this.versuch()}`,
  );
  /** Adresse und Höhe je Breite des Bildes, das gerade zu sehen ist. */
  protected readonly geladen = signal({ adresse: '', hoehe: 1.414 });
  protected readonly gescheitert = signal('');
  protected readonly bildDa = computed(() => this.geladen().adresse === this.bildadresse());

  protected readonly woerter = computed(() => {
    const text = this.text();
    const marken = this.marken();
    return (text?.woerter ?? []).map(([anfang, ende, links, oben, rechts, unten]) => ({
      text: text!.text.slice(anfang, ende),
      anfang,
      ende,
      art: artVon(anfang, ende, marken),
      links: links / 100,
      oben: oben / 100,
      breite: (rechts - links) / 100,
      hoehe: (unten - oben) / 100,
    }));
  });

  /** Zählt mit, damit die Ansicht auch dann zur Stelle springt, wenn sie schon gewählt ist. */
  private readonly spruenge = signal(0);
  private readonly flaeche = viewChild<ElementRef<HTMLElement>>('flaeche');

  constructor() {
    afterRenderEffect(() => {
      this.stelle();
      this.spruenge();
      const flaeche = this.flaeche()?.nativeElement;
      const bereit = this.marken().length && this.text() && (this.alsText() || this.bildDa());
      if (flaeche && bereit) {
        this.zeigeFund(flaeche);
      }
    });
  }

  /** Zurück zur gewählten Fundstelle, falls es eine gibt. */
  zeigeStelle() {
    if (this.fundstellen().length) {
      this.springe(0);
    }
  }

  protected geheZu(seite: number) {
    this.meldung.set(undefined);
    this.seite.set(this.begrenze(seite));
  }

  protected springe(schritt: number) {
    this.meldung.set(undefined);
    const anzahl = this.fundstellen().length;
    this.stelle.update((stelle) => (stelle + schritt + anzahl) % anzahl);
    // Auch wenn zwischendurch geblättert wurde und die Stelle auf derselben Seite liegt
    this.seite.set(this.fundstellen()[this.stelle()].seite);
    this.spruenge.update((spruenge) => spruenge + 1);
  }

  protected merkeBild(bild: HTMLImageElement) {
    this.geladen.set({
      adresse: bild.getAttribute('src')!,
      hoehe: bild.naturalHeight / bild.naturalWidth,
    });
  }

  protected versucheErneut() {
    this.versuch.update((versuch) => versuch + 1);
  }

  protected async kopiereSeite() {
    const geklappt = await this.zwischenablage.kopiere(this.text()?.text ?? '');
    this.meldung.set(geklappt ? 'betrachter.kopiert' : 'betrachter.nichtKopiert');
  }

  /** Jedes Wort ist ein eigenes Element, der Browser setzte sie untereinander. Hier zählt der Text der Seite. */
  protected kopiereAuswahl(ereignis: ClipboardEvent, schicht: HTMLElement) {
    const auswahl = schicht.ownerDocument.getSelection();
    const gewaehlt = this.woerter().filter((_, i) =>
      auswahl?.containsNode(schicht.children[i], true),
    );
    if (gewaehlt.length && ereignis.clipboardData) {
      const text = this.text()!.text.slice(gewaehlt[0].anfang, gewaehlt.at(-1)!.ende);
      ereignis.clipboardData.setData('text/plain', text);
      ereignis.preventDefault();
    }
  }

  private begrenze(seite: number) {
    return Math.min(Math.max(1, Math.trunc(seite) || 1), this.seiten());
  }

  /** Springt zur ersten Marke der gewählten Fundstelle. */
  private zeigeFund(flaeche: HTMLElement) {
    const stelle = this.fundstellen().at(this.stelle());
    if (stelle?.seite !== this.seite()) {
      return;
    }
    const [erste] = markenAuf(this.seite(), [stelle]);
    [...flaeche.querySelectorAll<HTMLElement>('[data-ende]')]
      .find((teil) => Number(teil.dataset['ende']) > erste.anfang)
      ?.scrollIntoView({ block: 'center', inline: 'center' });
  }
}
