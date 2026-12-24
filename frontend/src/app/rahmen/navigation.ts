import { Component, inject, input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { Symbolbild } from '../bausteine/symbol';
import { OffeneVorschlaege } from '../eingang/offene-vorschlaege';
import { Texte } from '../sprache/texte';
import type { Bereich } from './bereiche';

/** Links zu den Bereichen, als Liste an der Seite oder als Leiste am unteren Rand. */
@Component({
  selector: 'app-navigation',
  imports: [RouterLink, RouterLinkActive, Symbolbild],
  template: `
    <nav [attr.aria-label]="t('app.hauptmenue')">
      <ul>
        @for (bereich of bereiche(); track bereich.adresse) {
          <li>
            <a
              [routerLink]="['/', bereich.adresse]"
              routerLinkActive="gewaehlt"
              ariaCurrentWhenActive="page"
              [attr.aria-label]="
                zaehler(bereich) ? t('eingang.imMenue', { anzahl: zaehler(bereich) }) : null
              "
            >
              <app-symbol [name]="bereich.adresse" />
              <span>{{ t(bereich.name) }}</span>
              @if (zaehler(bereich); as anzahl) {
                <span class="zaehler">{{ anzahl > 99 ? '99+' : anzahl }}</span>
              }
            </a>
          </li>
        }
      </ul>
    </nav>
  `,
  styleUrl: './navigation.css',
  host: { '[class]': 'form()' },
})
export class Navigation {
  protected readonly t = inject(Texte).t;
  private readonly offene = inject(OffeneVorschlaege);
  readonly bereiche = input.required<readonly Bereich[]>();
  readonly form = input.required<'liste' | 'leiste'>();

  protected zaehler({ adresse }: Bereich) {
    return adresse === 'eingang' ? this.offene.anzahl() : 0;
  }
}
