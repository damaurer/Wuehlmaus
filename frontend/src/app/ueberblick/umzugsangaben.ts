import { Component, inject, input, output } from '@angular/core';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Was sich ändert und ab wann. Mit dem Speichern entsteht die Liste. */
@Component({
  selector: 'app-umzugsangaben',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <app-eingabe
        feld="anschrift"
        [titel]="t('umzug.anschrift')"
        [hilfe]="t('umzug.anschrift.hilfe')"
        [wert]="wechsel()?.anschrift ?? ''"
        [pflicht]="false"
        [hoechstens]="200"
      />
      <app-eingabe
        feld="iban"
        [titel]="t('umzug.iban')"
        [hilfe]="t('umzug.iban.hilfe')"
        [wert]="wechsel()?.iban ?? ''"
        [pflicht]="false"
        [hoechstens]="50"
      />
      <app-eingabe
        feld="gueltigAb"
        [titel]="t('umzug.gueltigAb')"
        [datum]="true"
        [wert]="wechsel()?.gueltigAb ?? ''"
      />
      <button app-knopf art="haupt">
        {{ wechsel() ? t('allgemein.speichern') : t('umzug.beginnen') }}
      </button>
    </form>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
  `,
})
export class Umzugsangaben {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  /** Fehlt am Anfang. */
  readonly wechsel = input<components['schemas']['Wechsel']>();
  readonly gespeichert = output();

  protected readonly speichere = async (werte: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/mitteilungen', {
      inhalt: {
        anschrift: werte['anschrift'],
        iban: werte['iban'],
        gueltigAb: werte['gueltigAb'] || undefined,
      },
    });
    this.gespeichert.emit();
  };
}
