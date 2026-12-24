import { HttpClient, HttpErrorResponse, httpResource } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Heimnetz } from '../rahmen/heimnetz';
import type { paths } from './beschreibung';

type AntwortVon<Adresse> = Adresse extends {
  get: { responses: { 200: { content: { 'application/json': infer Antwort } } } };
}
  ? Antwort
  : never;

/** Alle Adressen, die sich lesen lassen. */
type Lesbar = {
  [Adresse in keyof paths]: AntwortVon<paths[Adresse]> extends never ? never : Adresse;
}[keyof paths];

/** Werte für `{…}` in der Adresse und für das, was hinter dem Fragezeichen steht. */
type Leseangaben<Eintrag> = Eintrag extends { get: { parameters: infer Teile } }
  ? (Teile extends { path: infer Pfad } ? { pfad: Pfad } : unknown) &
      (Teile extends { query: infer Suche }
        ? { suche: Suche }
        : Teile extends { query?: infer Suche }
          ? { suche?: Suche }
          : unknown)
  : never;

type Werte = Record<string, string | number | boolean | undefined>;

/**
 * Liest eine Adresse der API. Adresse, Angaben und Antwort prüft der Build gegen `api/openapi.json`.
 * Neu geladen wird, wenn sich ein Signal in `angaben` ändert oder die Verbindung zum Heimnetz
 * zurückkommt. Liefert `angaben` nichts, gibt es keinen Aufruf.
 */
export function lies<Adresse extends Lesbar>(
  adresse: Adresse,
  angaben?: () => Leseangaben<paths[Adresse]> | undefined,
) {
  const heimnetz = inject(Heimnetz);
  return httpResource<AntwortVon<paths[Adresse]>>(() => {
    heimnetz.rueckkehren();
    const werte = angaben ? angaben() : {};
    if (!werte) {
      return undefined;
    }
    const { pfad = {}, suche = {} } = werte as { pfad?: Werte; suche?: Werte };
    const params = Object.entries(suche).filter(([, wert]) => wert !== undefined);
    return {
      url: mitWerten(adresse, pfad),
      params: Object.fromEntries(params) as Record<string, string | number | boolean>,
    };
  });
}

function mitWerten(adresse: string, pfad: Werte) {
  return adresse.replace(/{(\w+)}/g, (_, name: string) => encodeURIComponent(String(pfad[name])));
}

type Methode = 'post' | 'put' | 'delete';

/** Alle Adressen, die diese Methode kennen. */
type Aenderbar<M extends Methode> = {
  [Adresse in keyof paths]: paths[Adresse] extends Record<M, object> ? Adresse : never;
}[keyof paths];

type Vorgang<M extends Methode, Adresse extends keyof paths> =
  paths[Adresse] extends Record<M, infer V> ? V : never;

/** Was der Aufruf braucht: Werte für `{…}` in der Adresse und den Inhalt. */
type Angaben<V> = (V extends { parameters: { path: infer Pfad } } ? { pfad: Pfad } : unknown) &
  (V extends { requestBody: { content: { 'application/json': infer Inhalt } } }
    ? { inhalt: Inhalt }
    : unknown);

/** Was der Aufruf liefert, bei den meisten nichts. */
type Ergebnis<V> = V extends {
  responses: { 200: { content: { 'application/json': infer Antwort } } };
}
  ? Antwort
  : void;

/** Ändert etwas über die API. Auch hier prüft der Build Adresse und Angaben. */
@Injectable({ providedIn: 'root' })
export class Aenderung {
  private readonly http = inject(HttpClient);

  /** Lehnt das Backend ab, schlägt der Aufruf fehl. Den Text dazu liefert `fehlertext`. */
  async sende<M extends Methode, Adresse extends Aenderbar<M>>(
    methode: M,
    adresse: Adresse,
    angaben: Angaben<Vorgang<M, Adresse>>,
  ): Promise<Ergebnis<Vorgang<M, Adresse>>> {
    const { pfad = {}, inhalt } = angaben as { pfad?: Record<string, string>; inhalt?: unknown };
    const antwort = this.http.request(methode, mitWerten(adresse, pfad), { body: inhalt });
    return (await firstValueFrom(antwort)) as Ergebnis<Vorgang<M, Adresse>>;
  }
}

/** Der Grund für einen gescheiterten Aufruf, so wie ihn die Oberfläche zeigt. */
export function fehlertext(fehler: unknown): string {
  if (fehler instanceof HttpErrorResponse) {
    if (fehler.status === 0) {
      return 'Keine Verbindung zur Wühlmaus. Versuche es gleich noch einmal.';
    }
    const detail: unknown = fehler.error?.detail;
    if (typeof detail === 'string') {
      return detail;
    }
  }
  return 'Das hat nicht geklappt. Versuche es gleich noch einmal.';
}
