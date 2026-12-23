import { Routes } from '@angular/router';
import { BEREICHE, routenAus } from './rahmen/bereiche';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'assistent' },
  ...routenAus(BEREICHE),
  {
    path: '**',
    title: 'Seite nicht gefunden',
    loadComponent: () => import('./nicht-gefunden/nicht-gefunden').then((m) => m.NichtGefunden),
  },
];
