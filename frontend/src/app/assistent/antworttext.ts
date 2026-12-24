import { Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Marke } from '../dokumente/fundstelle';
import type { Karte } from './antwortstrom';
import { Texte } from '../sprache/texte';

type Teil = { text: string; unbelegt?: boolean; quelle?: Karte };

/**
 * Zerlegt eine Antwort in gewöhnlichen Text, Verweise wie `[2]` und Angaben, die in keiner Textstelle
 * stehen. Ein Verweis ohne passendes Dokument bleibt Text.
 */
export function zerlegeAntwort(
  text: string,
  karten: readonly Karte[],
  unbelegt: readonly Marke[],
): Teil[] {
  const teile: Teil[] = [];
  const ergaenze = (teil: Teil) => teil.text && teile.push(teil);
  const besondere = [
    ...unbelegt.map(({ anfang, ende }) => ({
      anfang,
      ende,
      teil: { text: text.slice(anfang, ende), unbelegt: true } as Teil,
    })),
    ...[...text.matchAll(/\[(\d{1,2})\]/g)].flatMap((treffer) => {
      const quelle = karten.find((karte) => karte.nr === Number(treffer[1]));
      return quelle
        ? [
            {
              anfang: treffer.index,
              ende: treffer.index + treffer[0].length,
              teil: { text: treffer[1], quelle } as Teil,
            },
          ]
        : [];
    }),
  ].sort((a, b) => a.anfang - b.anfang);
  let ab = 0;
  for (const { anfang, ende, teil } of besondere) {
    ergaenze({ text: text.slice(ab, anfang) });
    ergaenze(teil);
    ab = ende;
  }
  ergaenze({ text: text.slice(ab) });
  return teile;
}

/** Eine Antwort des Assistenten. Verweise öffnen das Dokument an der Fundstelle. */
@Component({
  selector: 'app-antworttext',
  imports: [RouterLink],
  // Ohne Umbrüche, sie würden im Text sichtbar.
  template:
    '@for (teil of teile(); track $index) {@if (teil.quelle; as quelle) {<a [routerLink]="[\'/dokumente\', quelle.dokument.nummer]" [queryParams]="{ frage: frage() || null, seite: quelle.seite }" [title]="quelle.dokument.titel" [attr.aria-label]="t(\'chat.quelle\', { nr: quelle.nr, titel: quelle.dokument.titel })">{{ teil.text }}</a>} @else if (teil.unbelegt) {<mark>{{ teil.text }}<span class="nur-vorlesen"> {{ t(\'chat.nichtBelegt\') }}</span></mark>} @else {<ng-container>{{ teil.text }}</ng-container>}}',
  styles: `
    :host {
      white-space: pre-wrap;
    }
    a {
      display: inline-block;
      min-width: 1.5rem;
      margin: 0 1px;
      padding: 0 5px;
      background: var(--farbe-auswahl);
      border-radius: var(--rundung);
      font-size: 0.8125rem;
      line-height: 1.5rem;
      text-align: center;
      text-decoration: none;
    }
    a:hover {
      text-decoration: underline;
    }
    mark {
      color: var(--farbe-warnung);
      background: var(--farbe-warnung-flaeche);
      text-decoration: underline wavy;
      text-decoration-skip-ink: none;
      text-underline-offset: 3px;
    }
    .nur-vorlesen {
      position: absolute;
      width: 1px;
      height: 1px;
      overflow: hidden;
      clip-path: inset(50%);
    }
  `,
})
export class Antworttext {
  protected readonly t = inject(Texte).t;
  readonly text = input.required<string>();
  readonly karten = input<readonly Karte[]>([]);
  readonly unbelegt = input<readonly Marke[]>([]);
  readonly frage = input<string>();
  protected readonly teile = computed(() =>
    zerlegeAntwort(this.text(), this.karten(), this.unbelegt()),
  );
}
