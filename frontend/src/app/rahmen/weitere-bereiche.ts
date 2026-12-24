import { Menu, MenuContent, MenuItem, MenuTrigger } from '@angular/aria/menu';
import { Component, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { DEUTSCH } from '../../sprachen/sprachen';
import { Symbolbild } from '../bausteine/symbol';
import { Texte } from '../sprache/texte';
import type { Bereich } from './bereiche';

/** Aufklappmenü am Handy für die Bereiche, die nicht in der Leiste stehen. */
@Component({
  selector: 'app-weitere-bereiche',
  imports: [Menu, MenuContent, MenuItem, MenuTrigger, Symbolbild],
  templateUrl: './weitere-bereiche.html',
  styleUrl: './weitere-bereiche.css',
})
export class WeitereBereiche {
  readonly bereiche = input.required<readonly Bereich[]>();
  private readonly router = inject(Router);
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly sprache = this.texte.sprache;
  protected readonly deutsch = DEUTSCH;

  protected oeffne(adresse: string | undefined) {
    if (adresse === 'konto') {
      void this.router.navigate(['/einstellungen'], { fragment: 'konto' });
    } else if (adresse) {
      void this.router.navigate(['/', adresse]);
    }
  }
}
