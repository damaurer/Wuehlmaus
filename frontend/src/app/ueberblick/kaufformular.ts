import { Component, inject, input, output } from '@angular/core';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Nimmt ein Dokument bei den Käufen auf oder ändert, was dort dazu steht. */
@Component({
  selector: 'app-kaufformular',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <app-eingabe
        [titel]="t('kauf.name')"
        feld="name"
        [pflicht]="false"
        [hoechstens]="120"
        [wert]="angaben()?.name ?? ''"
        [hilfe]="t('kauf.name.hilfe')"
      />
      <app-eingabe
        [titel]="t('kauf.gekauftAm')"
        feld="gekauftAm"
        [datum]="true"
        [pflicht]="false"
        [wert]="angaben()?.gekauftAm ?? ''"
        [hilfe]="t('kauf.gekauftAm.hilfe')"
      />
      <app-eingabe
        [titel]="t('kauf.garantieBis')"
        feld="garantieBis"
        [datum]="true"
        [pflicht]="false"
        [wert]="angaben()?.garantieBis ?? ''"
        [hilfe]="t('kauf.garantieBis.hilfe')"
      />
      <button type="submit" app-knopf>{{ t('allgemein.speichern') }}</button>
    </form>
  `,
  styleUrl: '../dokumente/ordnerwahl.css',
})
export class Kaufformular {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  /** Was jemand selbst eingetragen hat. */
  readonly angaben = input<components['schemas']['Kaufangaben']>();
  readonly gespeichert = output();

  protected readonly speichere = async (felder: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/kauf', {
      pfad: { nummer: this.nummer() },
      inhalt: {
        wunsch: 'AUFNEHMEN',
        name: felder['name'].trim() || undefined,
        gekauftAm: felder['gekauftAm'] || undefined,
        garantieBis: felder['garantieBis'] || undefined,
      },
    });
    this.gespeichert.emit();
  };
}
