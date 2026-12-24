import type deutsch from './de.json';

/** Jeder Text der Oberfläche. Fehlt einer in `de.json`, scheitert der Build. */
export type Schluessel = keyof typeof deutsch;

/** Eine Übersetzung. Was darin fehlt, erscheint auf Deutsch. */
export type Uebersetzung = Partial<Record<Schluessel, string>>;

export interface Sprache {
  /** Kürzel wie im Browser, etwa `pt`. Steht im Konto der Person und im `lang` der Seite. */
  readonly code: string;
  /** In der eigenen Schreibweise. */
  readonly name: string;
  readonly richtung?: 'rtl';
  /** Weitere Kürzel, unter denen Browser diese Sprache nennen. */
  readonly auch?: readonly string[];
  readonly laden: () => Promise<{ default: Uebersetzung }>;
}

/** Das Original. Es steckt schon in der Anwendung und braucht keinen Hinweis auf KI. */
export const DEUTSCH: Sprache = {
  code: 'de',
  name: 'Deutsch',
  laden: () => import('./de.json'),
};

/**
 * Alle Sprachen, die zur Wahl stehen. Für eine weitere genügt hier ein Eintrag und daneben ihre Datei:
 * `{ code: 'en', name: 'English', laden: () => import('./en.json') }`
 */
export const SPRACHEN: readonly Sprache[] = [DEUTSCH];
