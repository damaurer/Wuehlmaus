import { Component, computed, input } from '@angular/core';
import type { components } from '../api/beschreibung';

export type Marke = components['schemas']['Marke'];
export type Fundstelle = components['schemas']['Fundstelle'];

/** Zeichen vor der ersten Marke und insgesamt in einem Auszug. */
const VORLAUF = 60;
const LAENGE = 180;

/** @param ganz Hier passt nur die Bedeutung, deshalb gilt die ganze Stelle statt einzelner Wörter. */
export interface Markierung extends Marke {
  ganz?: boolean;
}

/** Was auf einer Seite zu markieren ist. */
export function markenAuf(seite: number, fundstellen: readonly Fundstelle[]): Markierung[] {
  return fundstellen
    .filter((stelle) => stelle.seite === seite)
    .flatMap(({ anfang, ende, marken }) =>
      marken.length ? marken : [{ anfang, ende, ganz: true }],
    );
}

export function beruehrt(marke: Marke, anfang: number, ende: number) {
  return anfang < marke.ende && ende > marke.anfang;
}

/** Wie dieses Stück Text markiert ist. Einzelne Wörter gehen vor. */
export function artVon(anfang: number, ende: number, marken: readonly Markierung[]) {
  const treffend = marken.filter((marke) => beruehrt(marke, anfang, ende));
  return treffend.length ? (treffend.some((marke) => !marke.ganz) ? 'wort' : 'ganz') : undefined;
}

/** Zerlegt den Text an den Marken. Sie dürfen sich überschneiden und in beliebiger Reihenfolge stehen. */
export function zerlege(text: string, marken: readonly Markierung[]) {
  const grenzen = [0, text.length, ...marken.flatMap(({ anfang, ende }) => [anfang, ende])]
    .filter((grenze, i, alle) => grenze <= text.length && alle.indexOf(grenze) === i)
    .sort((a, b) => a - b);
  return grenzen.slice(1).map((ende, i) => ({
    text: text.slice(grenzen[i], ende),
    ende,
    art: artVon(grenzen[i], ende, marken),
  }));
}

/** Ein kurzes Stück um die erste Marke, mit ganzen Wörtern am Rand. */
export function auszug(text: string, marken: readonly Marke[]) {
  const erste = Math.min(...marken.map((marke) => marke.anfang), text.length);
  let ab = marken.length ? Math.max(0, erste - VORLAUF) : 0;
  let bis = Math.min(text.length, ab + LAENGE);
  if (ab > 0) {
    const luecke = text.slice(ab, erste).search(/\s/);
    ab = luecke < 0 ? erste : ab + luecke + 1;
  }
  if (bis < text.length) {
    const luecke = text.slice(ab, bis).search(/\s\S*$/);
    bis = luecke <= 0 ? bis : ab + luecke;
  }
  return {
    text: (ab > 0 ? '… ' : '') + text.slice(ab, bis) + (bis < text.length ? ' …' : ''),
    marken: marken
      .filter((marke) => beruehrt(marke, ab, bis))
      .map(({ anfang, ende }) => {
        const versatz = (ab > 0 ? 2 : 0) - ab;
        return { anfang: Math.max(anfang, ab) + versatz, ende: Math.min(ende, bis) + versatz };
      }),
  };
}

/** Die Marken eines Ausschnitts, gezählt von dessen Anfang. */
export function markenIn(marken: readonly Markierung[], anfang: number, ende: number) {
  return marken
    .filter((marke) => beruehrt(marke, anfang, ende))
    .map((marke) => ({
      ...marke,
      anfang: Math.max(marke.anfang, anfang) - anfang,
      ende: Math.min(marke.ende, ende) - anfang,
    }));
}

/** Text mit gelb markierten Fundstellen. */
@Component({
  selector: 'app-markierter-text',
  // Ohne Umbrüche, sie würden in der Textansicht sichtbar.
  template:
    '@for (teil of teile(); track $index) {@if (teil.art) {<mark [class.ganz]="teil.art === \'ganz\'" [attr.data-ende]="ab() + teil.ende">{{ teil.text }}</mark>} @else {<ng-container>{{ teil.text }}</ng-container>}}',
})
export class MarkierterText {
  readonly text = input.required<string>();
  readonly marken = input<readonly Markierung[]>([]);
  /** So viel Text der Seite steht davor. Die Marken zählen vom Anfang der Seite. */
  readonly ab = input(0);
  protected readonly teile = computed(() => {
    const ab = this.ab();
    return zerlege(this.text(), markenIn(this.marken(), ab, ab + this.text().length));
  });
}
