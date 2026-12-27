import { Component, computed, input } from '@angular/core';
import { type Markierung, MarkierterText } from './fundstelle';

/** @param ab Stelle im Text der Seite */
interface Stueck {
  text: string;
  ab: number;
}

/**
 * Zerlegt die lesbare Ansicht einer E-Rechnung. Ein Abschnitt beginnt nach einer Leerzeile mit seiner Überschrift,
 * eine Angabe steht als `Name: Wert` in einer Zeile. Wie der Text entsteht, steht in Rechnungsansicht.java.
 */
export function abschnitte(text: string) {
  let ab = 0;
  return text.split('\n\n').map((abschnitt) => {
    const [titel, ...zeilen] = abschnitt.split('\n').map((zeile): Stueck => {
      const stueck = { text: zeile, ab };
      ab += zeile.length + 1;
      return stueck;
    });
    ab += 1;
    return {
      titel,
      zeilen: zeilen.map((zeile) => {
        const name = /^[^:]{1,60}: (?=.)/.exec(zeile.text)?.[0].length ?? 0;
        return {
          name: name ? { text: zeile.text.slice(0, name - 1), ab: zeile.ab } : undefined,
          wert: { text: zeile.text.slice(name), ab: zeile.ab + name },
        };
      }),
    };
  });
}

/** Die Daten einer E-Rechnung, übersichtlich statt als fortlaufender Text. */
@Component({
  selector: 'app-rechnungsansicht',
  imports: [MarkierterText],
  // Die Ansicht ist wie jedes Dokument in einer festen Sprache geschrieben, egal in welcher die App läuft.
  host: { lang: 'de', dir: 'ltr' },
  template: `
    @for (abschnitt of abschnitte(); track $index) {
      <section>
        <h2>
          <app-markierter-text
            [text]="abschnitt.titel.text"
            [ab]="abschnitt.titel.ab"
            [marken]="marken()"
          />
        </h2>
        @for (zeile of abschnitt.zeilen; track $index) {
          <p [class.angabe]="zeile.name">
            @if (zeile.name; as name) {
              <app-markierter-text
                class="name"
                [text]="name.text"
                [ab]="name.ab"
                [marken]="marken()"
              />
            }
            <app-markierter-text
              class="wert"
              [text]="zeile.wert.text"
              [ab]="zeile.wert.ab"
              [marken]="marken()"
            />
          </p>
        }
      </section>
    }
  `,
  styleUrl: './rechnungsansicht.css',
})
export class Rechnungsansicht {
  readonly text = input.required<string>();
  readonly marken = input<readonly Markierung[]>([]);
  protected readonly abschnitte = computed(() => abschnitte(this.text()));
}
