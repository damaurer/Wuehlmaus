import { Type } from '@angular/core';
import { Routes } from '@angular/router';
import type { SymbolName } from '../bausteine/symbol';

export interface Bereich {
  /** Erster Teil der Adresse, zugleich der Name des Symbols. */
  readonly adresse: SymbolName;
  readonly name: string;
  /** Steht im Menü an der Seite. */
  readonly menue: boolean;
  /** Steht am Handy in der Leiste am unteren Rand. Bereiche nur aus dem Menü stehen dort oben rechts. */
  readonly leiste: boolean;
  /** Lädt die Ansicht bei Bedarf. Solange die Angabe fehlt, ist der Bereich leer und bleibt ausgeblendet. */
  readonly laden?: () => Promise<Type<unknown>>;
  /** Weitere Adressen, die mit der des Bereichs beginnen. */
  readonly unterseiten?: Routes;
}

/** Alle Bereiche in der Reihenfolge des Menüs. */
export const BEREICHE: readonly Bereich[] = [
  {
    adresse: 'assistent',
    name: 'Assistent',
    menue: true,
    leiste: true,
    laden: () => import('../assistent/assistent').then((m) => m.Assistent),
  },
  {
    adresse: 'dokumente',
    name: 'Dokumente',
    menue: true,
    leiste: true,
    laden: () => import('../dokumente/dokumente').then((m) => m.Dokumente),
    unterseiten: [
      {
        path: 'einlesen',
        title: 'Stand des Einlesens',
        loadComponent: () => import('../dokumente/einlesen').then((m) => m.Einlesen),
      },
      {
        path: ':nummer',
        title: 'Dokument',
        loadComponent: () => import('../dokumente/dokument').then((m) => m.Dokumentseite),
      },
    ],
  },
  { adresse: 'erfassen', name: 'Erfassen', menue: false, leiste: true },
  { adresse: 'eingang', name: 'Eingang', menue: true, leiste: true },
  { adresse: 'ueberblick', name: 'Überblick', menue: true, leiste: true },
  { adresse: 'ablageorte', name: 'Ablageorte', menue: true, leiste: false },
  { adresse: 'quellen', name: 'Quellen', menue: true, leiste: false },
  {
    adresse: 'einstellungen',
    name: 'Einstellungen',
    menue: true,
    leiste: false,
    laden: () => import('../einstellungen/einstellungen').then((m) => m.Einstellungen),
  },
];

/** Welche Bereiche an welcher Stelle erscheinen. */
export function menueAus(bereiche: readonly Bereich[]) {
  const sichtbar = bereiche.filter((bereich) => bereich.laden);
  return {
    seite: sichtbar.filter((bereich) => bereich.menue),
    leiste: sichtbar.filter((bereich) => bereich.leiste),
    weitere: sichtbar.filter((bereich) => !bereich.leiste),
  };
}

export function routenAus(bereiche: readonly Bereich[]): Routes {
  return bereiche.flatMap(({ adresse, name, laden, unterseiten = [] }) =>
    laden
      ? [
          { path: adresse, title: name, loadComponent: laden },
          ...unterseiten.map((seite) => ({ ...seite, path: `${adresse}/${seite.path}` })),
        ]
      : [],
  );
}
