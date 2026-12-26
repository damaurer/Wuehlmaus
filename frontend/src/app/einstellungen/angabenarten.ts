import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';

type Art = components['schemas']['Angabenstand']['art'];

export const ARTEN: Record<Art, Schluessel> = {
  ANSCHRIFT: 'fakt.art.anschrift',
  GEBURTSDATUM: 'fakt.art.geburtsdatum',
  GEBURTSORT: 'stammdaten.art.geburtsort',
  TELEFON: 'stammdaten.art.telefon',
  EMAIL: 'stammdaten.art.email',
  IBAN: 'fakt.art.iban',
  STEUER_ID: 'fakt.art.steuerId',
  STEUERNUMMER: 'fakt.art.steuernummer',
  SOZIALVERSICHERUNGSNUMMER: 'stammdaten.art.sozialversicherungsnummer',
  KRANKENVERSICHERTENNUMMER: 'stammdaten.art.krankenversichertennummer',
  AUSWEISNUMMER: 'stammdaten.art.ausweisnummer',
};
