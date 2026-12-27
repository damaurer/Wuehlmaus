import { Component, computed, inject, input, linkedSignal } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Texte } from '../sprache/texte';
import type { Takt, Vertrag, Zeitpunkt } from './vertragstexte';

type Einheit = components['schemas']['Kuendigungsfrist']['einheit'];

const TAKTE: Record<Takt, Schluessel> = {
  WOCHE: 'vertrag.takt.WOCHE',
  VIER_WOCHEN: 'vertrag.takt.VIER_WOCHEN',
  MONAT: 'vertrag.takt.MONAT',
  QUARTAL: 'vertrag.takt.QUARTAL',
  HALBJAHR: 'vertrag.takt.HALBJAHR',
  JAHR: 'vertrag.takt.JAHR',
};
const EINHEITEN: Record<Einheit, Schluessel> = {
  TAGE: 'vertrag.einheit.TAGE',
  WOCHEN: 'vertrag.einheit.WOCHEN',
  MONATE: 'vertrag.einheit.MONATE',
};
const ZEITPUNKTE: Record<Zeitpunkt, Schluessel> = {
  LAUFZEITENDE: 'vertrag.zeitpunkt.LAUFZEITENDE',
  MONATSENDE: 'vertrag.zeitpunkt.MONATSENDE',
  QUARTALSENDE: 'vertrag.zeitpunkt.QUARTALSENDE',
  HALBJAHRESENDE: 'vertrag.zeitpunkt.HALBJAHRESENDE',
  JAHRESENDE: 'vertrag.zeitpunkt.JAHRESENDE',
  TERMIN: 'vertrag.zeitpunkt.TERMIN',
  JEDERZEIT: 'vertrag.zeitpunkt.JEDERZEIT',
};

let anzahl = 0;

/** Alle Angaben zu einem Vertrag, für `app-formular`. Die Werte liest `handangaben`. */
@Component({
  selector: 'app-vertragsfelder',
  imports: [Eingabe],
  template: `
    <app-eingabe
      [titel]="t('vertrag.name')"
      feld="name"
      [hoechstens]="120"
      [wert]="vertrag()?.name ?? name()"
    />
    <app-eingabe
      [titel]="t('vertrag.betrag')"
      feld="betrag"
      [pflicht]="false"
      [hoechstens]="20"
      [wert]="betrag()"
    />
    <div class="feld">
      <label [for]="id + 'takt'">{{ t('vertrag.takt') }}</label>
      <select [id]="id + 'takt'" name="takt">
        @for (takt of takte; track takt[0]) {
          <option [value]="takt[0]" [selected]="takt[0] === (vertrag()?.kosten?.takt ?? 'MONAT')">
            {{ t(takt[1]) }}
          </option>
        }
      </select>
    </div>
    <app-eingabe
      [titel]="t('vertrag.feld.BEGINN')"
      feld="beginn"
      [datum]="true"
      [pflicht]="false"
      [wert]="vertrag()?.beginn ?? ''"
    />
    <app-eingabe
      [titel]="t('vertrag.feld.LAUFZEIT')"
      feld="laufzeit"
      [zahl]="true"
      [pflicht]="false"
      [hilfe]="t('vertrag.laufzeit.hilfe')"
      [wert]="text(vertrag()?.laufzeit)"
    />
    <app-eingabe
      [titel]="t('vertrag.feld.VERLAENGERUNG')"
      feld="verlaengerung"
      [zahl]="true"
      [pflicht]="false"
      [hilfe]="t('vertrag.verlaengerung.hilfe')"
      [wert]="text(vertrag()?.verlaengerung)"
    />
    <app-eingabe
      [titel]="t('vertrag.feld.FRIST')"
      feld="anzahl"
      [zahl]="true"
      [pflicht]="false"
      [wert]="text(vertrag()?.frist?.anzahl)"
    />
    <div class="feld">
      <label [for]="id + 'einheit'">{{ t('vertrag.einheit') }}</label>
      <select [id]="id + 'einheit'" name="einheit">
        @for (einheit of einheiten; track einheit[0]) {
          <option
            [value]="einheit[0]"
            [selected]="einheit[0] === (vertrag()?.frist?.einheit ?? 'MONATE')"
          >
            {{ t(einheit[1]) }}
          </option>
        }
      </select>
    </div>
    <div class="feld">
      <label [for]="id + 'zeitpunkt'">{{ t('vertrag.zeitpunkt') }}</label>
      <select #wahl [id]="id + 'zeitpunkt'" name="zeitpunkt" (change)="zeitpunkt.set(wahl.value)">
        <option value="">{{ t('vertrag.zeitpunkt.unbekannt') }}</option>
        @for (eine of zeitpunkte; track eine[0]) {
          <option [value]="eine[0]" [selected]="eine[0] === vertrag()?.frist?.zeitpunkt">
            {{ t(eine[1]) }}
          </option>
        }
      </select>
    </div>
    @if (zeitpunkt() === 'TERMIN') {
      <app-eingabe
        [titel]="t('vertrag.termine')"
        feld="termine"
        [hilfe]="t('vertrag.termine.hilfe')"
        [wert]="termine()"
      />
    }
    <app-eingabe
      [titel]="t('vertrag.feld.ENDE')"
      feld="ende"
      [datum]="true"
      [pflicht]="false"
      [hilfe]="t('vertrag.ende.hilfe')"
      [wert]="vertrag()?.ende ?? ''"
    />
  `,
  styleUrl: '../dokumente/ordnerwahl.css',
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 16px;
    }
  `,
})
export class Vertragsfelder {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  /** Was darin steht, füllt die Felder. */
  readonly vertrag = input<Vertrag>();
  /** Vorschlag für einen neuen */
  readonly name = input('');

  protected readonly id = `vertrag-${++anzahl}-`;
  protected readonly takte = Object.entries(TAKTE);
  protected readonly einheiten = Object.entries(EINHEITEN);
  protected readonly zeitpunkte = Object.entries(ZEITPUNKTE);

  protected readonly zeitpunkt = linkedSignal(
    () => (this.vertrag()?.frist?.zeitpunkt as string | undefined) ?? '',
  );
  protected readonly betrag = computed(() => {
    const betrag = this.vertrag()?.kosten?.betrag;
    return betrag === undefined ? '' : betrag.toFixed(2).replace('.', ',');
  });
  protected readonly termine = computed(() =>
    (this.vertrag()?.frist?.termine ?? [])
      .map(({ monat, tag }) => `${zweistellig(tag)}.${zweistellig(monat)}.`)
      .join(', '),
  );

  protected text(zahl: number | undefined) {
    return zahl === undefined ? '' : String(zahl);
  }
}

function zweistellig(zahl: number) {
  return String(zahl).padStart(2, '0');
}
