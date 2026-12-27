import { Component, computed, inject, input, linkedSignal } from '@angular/core';
import { lies } from '../api/api';
import { Texte } from '../sprache/texte';
import { MarkierterText, auszug, beruehrt } from './fundstelle';

/** So viel ist rund um die Stelle mindestens zu sehen, in Prozent der Breite und in Zeilen. */
const BREITE = 45;
const ZEILEN = 3;

/** Links, oben, Breite und Höhe in Prozent, `hoehe` und `oben` von der Höhe der Seite. */
interface Rechteck {
  links: number;
  oben: number;
  breite: number;
  hoehe: number;
}

/** Die Fläche um ein Rechteck auf der Seite. Am Rand rückt sie hinein, statt schmaler zu werden. */
export function umgebung({ links, oben, breite, hoehe }: Rechteck, zeile: number): Rechteck {
  const b = Math.min(100, Math.max(BREITE, breite + 8));
  const h = Math.min(100, hoehe + (ZEILEN - 1) * zeile);
  const rein = (wert: number, groesse: number) => Math.min(Math.max(0, wert), 100 - groesse);
  return {
    links: rein(links + breite / 2 - b / 2, b),
    oben: rein(oben + hoehe / 2 - h / 2, h),
    breite: b,
    hoehe: h,
  };
}

/** Eine Stelle aus dem Bild einer Seite, zum Vergleichen. Geht das nicht, der Text drum herum. */
@Component({
  selector: 'app-ausschnitt',
  imports: [MarkierterText],
  template: `
    @if (stelle(); as stelle) {
      <div
        class="bild"
        [style.aspect-ratio]="stelle.flaeche.breite / (stelle.flaeche.hoehe * verhaeltnis())"
      >
        <img
          #bild
          [src]="adresse()"
          [alt]="t('fakt.ausschnitt', { seite: seite(), text: auszug()?.text ?? '' })"
          [style.width.%]="10000 / stelle.flaeche.breite"
          [style.transform]="
            'translate(-' + stelle.flaeche.links + '%, -' + stelle.flaeche.oben + '%)'
          "
          (load)="verhaeltnis.set(bild.naturalHeight / bild.naturalWidth)"
          (error)="gescheitert.set(true)"
        />
        @for (wort of stelle.woerter; track $index) {
          <span
            [style.left.%]="wort.links"
            [style.top.%]="wort.oben"
            [style.width.%]="wort.breite"
            [style.height.%]="wort.hoehe"
          ></span>
        }
      </div>
    } @else if (auszug(); as auszug) {
      <p dir="auto"><app-markierter-text [text]="auszug.text" [marken]="auszug.marken" /></p>
    }
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
      max-width: 28rem;
    }
    .bild {
      position: relative;
      overflow: hidden;
      background: var(--farbe-flaeche);
      border: 1px solid var(--farbe-linie);
      border-radius: var(--rundung);
    }
    img {
      position: absolute;
      top: 0;
      left: 0;
      max-width: none;
    }
    span {
      position: absolute;
      background: var(--farbe-fundstelle);
      mix-blend-mode: multiply;
    }
    p {
      padding: 8px 12px;
      background: var(--farbe-flaeche);
      border-radius: var(--rundung);
      font-size: 0.9375rem;
      overflow-wrap: anywhere;
    }
  `,
})
export class Ausschnitt {
  protected readonly t = inject(Texte).t;

  readonly nummer = input.required<number>();
  readonly seite = input.required<number>();
  /** Zeichen im Text der Seite. */
  readonly anfang = input.required<number>();
  readonly ende = input.required<number>();

  private readonly inhalt = lies('/api/dokumente/{nummer}/seiten/{nr}', () => ({
    pfad: { nummer: this.nummer(), nr: this.seite() },
  }));

  /** Am Service Worker vorbei, wie alle Aufrufe der API. */
  protected readonly adresse = computed(
    () => `/api/dokumente/${this.nummer()}/seiten/${this.seite()}/bild?ngsw-bypass`,
  );
  protected readonly gescheitert = linkedSignal({
    source: this.adresse,
    computation: () => false,
  });
  /** Höhe je Breite der Seite. Bis das Bild da ist, wie bei A4. */
  protected readonly verhaeltnis = linkedSignal({
    source: this.adresse,
    computation: () => 1.414,
  });

  protected readonly auszug = computed(() =>
    this.inhalt.hasValue()
      ? auszug(this.inhalt.value().text, [{ anfang: this.anfang(), ende: this.ende() }])
      : undefined,
  );

  protected readonly stelle = computed(() => {
    const woerter = (this.inhalt.hasValue() ? (this.inhalt.value().woerter ?? []) : [])
      .filter(([anfang, ende]) =>
        beruehrt({ anfang: this.anfang(), ende: this.ende() }, anfang, ende),
      )
      .map(([, , links, oben, rechts, unten]) => ({
        links: links / 100,
        oben: oben / 100,
        breite: (rechts - links) / 100,
        hoehe: (unten - oben) / 100,
      }));
    if (!woerter.length || this.gescheitert()) {
      return undefined;
    }
    const links = Math.min(...woerter.map((wort) => wort.links));
    const oben = Math.min(...woerter.map((wort) => wort.oben));
    const flaeche = umgebung(
      {
        links,
        oben,
        breite: Math.max(...woerter.map((wort) => wort.links + wort.breite)) - links,
        hoehe: Math.max(...woerter.map((wort) => wort.oben + wort.hoehe)) - oben,
      },
      Math.max(...woerter.map((wort) => wort.hoehe)),
    );
    return {
      flaeche,
      woerter: woerter.map((wort) => ({
        links: (100 * (wort.links - flaeche.links)) / flaeche.breite,
        oben: (100 * (wort.oben - flaeche.oben)) / flaeche.hoehe,
        breite: (100 * wort.breite) / flaeche.breite,
        hoehe: (100 * wort.hoehe) / flaeche.hoehe,
      })),
    };
  });
}
