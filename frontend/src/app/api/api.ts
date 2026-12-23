import { httpResource } from '@angular/common/http';
import { inject } from '@angular/core';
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

/**
 * Liest eine Adresse der API. Adresse und Antwort prüft der Build gegen `api/openapi.json`.
 * Kommt die Verbindung zum Heimnetz zurück, wird neu geladen.
 */
export function lies<Adresse extends Lesbar>(adresse: Adresse) {
  const heimnetz = inject(Heimnetz);
  return httpResource<AntwortVon<paths[Adresse]>>(() => {
    heimnetz.rueckkehren();
    return adresse;
  });
}
