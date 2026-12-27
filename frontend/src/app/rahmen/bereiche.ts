import { Type, inject } from '@angular/core';
import { Router, Routes } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import type { SymbolName } from '../bausteine/symbol';

export interface Bereich {
  /** Erster Teil der Adresse, zugleich der Name des Symbols. */
  readonly adresse: SymbolName;
  readonly name: Schluessel;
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
    name: 'bereich.assistent',
    menue: true,
    leiste: true,
    laden: () => import('../assistent/assistent').then((m) => m.Assistent),
  },
  {
    adresse: 'dokumente',
    name: 'bereich.dokumente',
    menue: true,
    leiste: true,
    laden: () => import('../dokumente/dokumente').then((m) => m.Dokumente),
    unterseiten: [
      {
        path: 'notiz',
        title: 'notiz.neu' satisfies Schluessel,
        loadComponent: () => import('../dokumente/neue-notiz').then((m) => m.NeueNotiz),
      },
      {
        path: 'einlesen',
        title: 'einlesen.titel' satisfies Schluessel,
        loadComponent: () => import('../dokumente/einlesen').then((m) => m.Einlesen),
      },
      {
        path: 'verlauf',
        title: 'verlauf.titel' satisfies Schluessel,
        loadComponent: () => import('../dokumente/verlauf').then((m) => m.Verlauf),
      },
      {
        path: 'papierkorb',
        title: 'papierkorb.titel' satisfies Schluessel,
        loadComponent: () => import('../dokumente/papierkorb').then((m) => m.Papierkorb),
      },
      {
        path: 'umsortieren',
        title: 'umsortierung.titel' satisfies Schluessel,
        loadComponent: () => import('../dokumente/umsortieren').then((m) => m.Umsortieren),
      },
      {
        path: 'ordner',
        title: 'beschraenkung.ordnerliste' satisfies Schluessel,
        loadComponent: () => import('../dokumente/ordnerzugriff').then((m) => m.Ordnerzugriff),
      },
      {
        path: ':nummer',
        title: 'dokument.dokument' satisfies Schluessel,
        loadComponent: () => import('../dokumente/dokument').then((m) => m.Dokumentseite),
      },
      {
        path: ':nummer/formular',
        title: 'formular.pruefen.titel' satisfies Schluessel,
        loadComponent: () =>
          import('../dokumente/formular-pruefung').then((m) => m.FormularPruefung),
      },
      {
        path: ':nummer/schreiben/:art',
        title: 'schreiben.titel' satisfies Schluessel,
        loadComponent: () => import('../schreiben/schreiben').then((m) => m.Schreiben),
      },
    ],
  },
  { adresse: 'erfassen', name: 'bereich.erfassen', menue: false, leiste: true },
  {
    adresse: 'eingang',
    name: 'bereich.eingang',
    menue: true,
    leiste: true,
    laden: () => import('../eingang/eingang').then((m) => m.Eingang),
    unterseiten: [
      {
        path: 'regeln',
        title: 'regel.titel' satisfies Schluessel,
        loadComponent: () => import('../eingang/regeln').then((m) => m.Regeln),
      },
      {
        path: 'abheften',
        title: 'abheften.titel' satisfies Schluessel,
        loadComponent: () => import('../eingang/abheften').then((m) => m.Abheften),
      },
      {
        path: 'verantwortliche',
        title: 'verantwortung.titel' satisfies Schluessel,
        loadComponent: () => import('../eingang/verantwortliche').then((m) => m.Verantwortliche),
      },
    ],
  },
  {
    adresse: 'ueberblick',
    name: 'bereich.ueberblick',
    menue: true,
    leiste: true,
    laden: () => import('../ueberblick/ueberblick').then((m) => m.Ueberblick),
    unterseiten: [
      {
        path: 'fristen',
        title: 'frist.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/fristen').then((m) => m.Fristen),
      },
      {
        path: 'kalender',
        title: 'kalender.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/kalender').then((m) => m.Kalender),
      },
      {
        path: 'formulare',
        title: 'formulare.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/formulare').then((m) => m.Formulare),
      },
      {
        path: 'rechnungen',
        title: 'frist.titel.rechnungen' satisfies Schluessel,
        data: { art: 'ZAHLUNG' },
        loadComponent: () => import('../ueberblick/fristen').then((m) => m.Fristen),
      },
      {
        path: 'rechnungen/:nummer',
        title: 'zahlung.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/zahlung').then((m) => m.Zahlungsseite),
      },
      {
        path: 'konten',
        title: 'konten.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/konten').then((m) => m.Konten),
      },
      {
        path: 'regelmaessig',
        title: 'erwartung.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/regelmaessig').then((m) => m.Regelmaessig),
      },
      {
        path: 'vergleich',
        title: 'vergleich.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/vergleich').then((m) => m.Vergleich),
      },
      {
        path: 'notfallmappe',
        title: 'notfall.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/notfallmappe').then((m) => m.Notfallmappe),
      },
      {
        path: 'umzug',
        title: 'umzug.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/umzug').then((m) => m.Umzug),
      },
      {
        path: 'kaeufe',
        title: 'kauf.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/kaeufe').then((m) => m.Kaeufe),
      },
      {
        path: 'steuermappe',
        title: 'steuer.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/steuermappe').then((m) => m.Steuermappe),
      },
      {
        // So verlinkt der Chat. Auf der Seite wechselt das Jahr, ohne dass sie neu entsteht.
        path: 'steuermappe/:jahr',
        redirectTo: ({ params, queryParams }) =>
          inject(Router).createUrlTree(['/ueberblick/steuermappe'], {
            queryParams: { ...queryParams, jahr: params['jahr'] },
          }),
      },
      {
        path: 'vertraege',
        title: 'vertrag.titel' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/vertraege').then((m) => m.Vertraege),
      },
      {
        path: 'vertraege/neu',
        title: 'vertrag.neu' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/neuer-vertrag').then((m) => m.NeuerVertrag),
      },
      {
        path: 'vertraege/:nummer',
        title: 'vertrag.vertrag' satisfies Schluessel,
        loadComponent: () => import('../ueberblick/vertrag').then((m) => m.Vertragsseite),
      },
    ],
  },
  {
    adresse: 'ablageorte',
    name: 'bereich.ablageorte',
    menue: true,
    leiste: false,
    laden: () => import('../ablageorte/ablageorte').then((m) => m.Ablageorte),
    unterseiten: [
      {
        path: 'etiketten',
        title: 'etikett.titel' satisfies Schluessel,
        loadComponent: () => import('../ablageorte/etiketten').then((m) => m.Etiketten),
      },
      {
        // Steht so auf gedruckten Etiketten und darf sich deshalb nie ändern.
        path: ':nummer',
        title: 'ortsinhalt.titel' satisfies Schluessel,
        loadComponent: () => import('../ablageorte/ortsinhalt').then((m) => m.Ortsinhalt),
      },
    ],
  },
  {
    adresse: 'quellen',
    name: 'bereich.quellen',
    menue: true,
    leiste: false,
    laden: () => import('../quellen/quellen').then((m) => m.Quellen),
    unterseiten: [
      {
        path: 'uebersprungen',
        title: 'uebersprungen.titel' satisfies Schluessel,
        loadComponent: () => import('../quellen/uebersprungen').then((m) => m.Uebersprungen),
      },
    ],
  },
  {
    adresse: 'einstellungen',
    name: 'bereich.einstellungen',
    menue: true,
    leiste: false,
    laden: () => import('../einstellungen/einstellungen').then((m) => m.Einstellungen),
    unterseiten: [
      {
        path: 'angaben',
        title: 'stammdaten.titel' satisfies Schluessel,
        loadComponent: () => import('../einstellungen/angaben').then((m) => m.Angaben),
      },
      {
        path: 'unterschrift',
        title: 'unterschrift.titel' satisfies Schluessel,
        loadComponent: () => import('../einstellungen/unterschrift').then((m) => m.Unterschrift),
      },
      {
        path: 'aufgaben',
        title: 'auftrag.titel' satisfies Schluessel,
        loadComponent: () => import('../einstellungen/aufgaben').then((m) => m.Aufgaben),
      },
    ],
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
