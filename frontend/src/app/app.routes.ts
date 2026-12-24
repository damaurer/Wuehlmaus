import { Routes } from '@angular/router';
import type { Schluessel } from '../sprachen/sprachen';
import { BEREICHE, routenAus } from './rahmen/bereiche';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'assistent' },
  ...routenAus(BEREICHE),
  {
    path: '**',
    title: 'app.seiteNichtGefunden' satisfies Schluessel,
    loadComponent: () => import('./nicht-gefunden/nicht-gefunden').then((m) => m.NichtGefunden),
  },
];
