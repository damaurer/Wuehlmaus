import { Component, computed, inject, input, output } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { betragAus } from './vertragstexte';

export type Steuerthema = components['schemas']['Belegthema']['thema'];

export const THEMEN: Record<Steuerthema, Schluessel> = {
  EINKOMMEN: 'steuer.thema.EINKOMMEN',
  KAPITAL: 'steuer.thema.KAPITAL',
  ARBEIT: 'steuer.thema.ARBEIT',
  SPENDEN: 'steuer.thema.SPENDEN',
  HANDWERKER: 'steuer.thema.HANDWERKER',
  VERSICHERUNGEN: 'steuer.thema.VERSICHERUNGEN',
  GESUNDHEIT: 'steuer.thema.GESUNDHEIT',
  KINDER: 'steuer.thema.KINDER',
  SONSTIGES: 'steuer.thema.SONSTIGES',
};

/** Nimmt ein Dokument in die Steuermappe auf oder ändert, was dort dazu steht. */
@Component({
  selector: 'app-belegformular',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <div class="feld">
        <label [for]="id()">{{ t('steuer.thema') }}</label>
        <select [id]="id()" name="thema">
          @for (eines of themen; track eines[0]) {
            <option [value]="eines[0]" [selected]="eines[0] === (thema() ?? 'SONSTIGES')">
              {{ t(eines[1]) }}
            </option>
          }
        </select>
      </div>
      <app-eingabe
        [titel]="t('steuer.jahr')"
        feld="jahr"
        [zahl]="true"
        [wert]="jahr()?.toString() ?? ''"
      />
      <app-eingabe
        [titel]="t('steuer.betrag')"
        feld="betrag"
        [pflicht]="false"
        [hoechstens]="20"
        [wert]="betragstext()"
        [hilfe]="t('steuer.betrag.hilfe')"
      />
      <button type="submit" app-knopf>{{ t('allgemein.speichern') }}</button>
    </form>
  `,
  styleUrl: '../dokumente/ordnerwahl.css',
})
export class Belegformular {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  protected readonly themen = Object.entries(THEMEN) as [Steuerthema, Schluessel][];

  readonly nummer = input.required<number>();
  readonly thema = input<Steuerthema>();
  readonly jahr = input<number>();
  readonly betrag = input<number>();
  readonly gespeichert = output();

  protected readonly id = computed(() => `steuerthema-${this.nummer()}`);
  protected readonly betragstext = computed(
    () => this.betrag()?.toFixed(2).replace('.', ',') ?? '',
  );

  protected readonly speichere = async ({ thema, jahr, betrag }: Record<string, string>) => {
    const zahl = betrag.trim() ? betragAus(betrag) : undefined;
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/steuerbeleg', {
      pfad: { nummer: this.nummer() },
      inhalt: {
        wunsch: 'AUFNEHMEN',
        thema: thema as Steuerthema,
        jahr: Number(jahr),
        // Was keine Zahl ist, käme sonst als „kein Betrag“ an, statt dass das Backend es ablehnt.
        betrag: Number.isNaN(zahl) ? -1 : zahl,
      },
    });
    this.gespeichert.emit();
  };
}
