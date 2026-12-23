import { Menu, MenuContent, MenuItem, MenuTrigger } from '@angular/aria/menu';
import { Component, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { Symbolbild } from '../bausteine/symbol';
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

  protected oeffne(adresse: string | undefined) {
    if (adresse) {
      void this.router.navigate(['/', adresse]);
    }
  }
}
