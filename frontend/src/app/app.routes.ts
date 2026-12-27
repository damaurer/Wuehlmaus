import { Routes } from '@angular/router';
import type { Schluessel } from '../sprachen/sprachen';
import { BEREICHE, routenAus } from './rahmen/bereiche';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'assistent' },
  ...routenAus(BEREICHE),
  {
    path: 'versand',
    title: 'versand.titel' satisfies Schluessel,
    loadComponent: () => import('./versand/postausgang').then((m) => m.Postausgang),
  },
  {
    path: 'versand/neu',
    title: 'versand.neu' satisfies Schluessel,
    loadComponent: () => import('./versand/neue-email').then((m) => m.NeueEmail),
  },
  {
    path: 'versand/antwort',
    title: 'antwort.titel' satisfies Schluessel,
    loadComponent: () => import('./versand/antwort').then((m) => m.Antwort),
  },
  {
    path: 'versand/formular',
    title: 'formular.senden' satisfies Schluessel,
    loadComponent: () => import('./versand/formular-email').then((m) => m.FormularEmail),
  },
  {
    path: 'versand/schreiben',
    title: 'schreiben.senden' satisfies Schluessel,
    loadComponent: () => import('./versand/schreiben-email').then((m) => m.SchreibenEmail),
  },
  {
    path: 'versand/:id',
    title: 'versand.pruefen' satisfies Schluessel,
    loadComponent: () => import('./versand/versandkarte').then((m) => m.Versandkarte),
  },
  {
    path: '**',
    title: 'app.seiteNichtGefunden' satisfies Schluessel,
    loadComponent: () => import('./nicht-gefunden/nicht-gefunden').then((m) => m.NichtGefunden),
  },
];
