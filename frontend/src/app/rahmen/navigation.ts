import { Component, inject, input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { Symbolbild } from '../bausteine/symbol';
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
            >
              <app-symbol [name]="bereich.adresse" />
              <span>{{ t(bereich.name) }}</span>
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
  readonly bereiche = input.required<readonly Bereich[]>();
  readonly form = input.required<'liste' | 'leiste'>();
}
