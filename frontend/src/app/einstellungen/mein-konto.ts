import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { fehlertext } from '../api/api';
import { Anmeldung } from '../anmeldung/anmeldung';

import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Sprachwahl } from '../sprache/sprachwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Anmeldedienst } from './anmeldedienst';

/** Abmelden, das eigene Passwort ändern und die Sprache wählen. */
@Component({
  selector: 'app-mein-konto',
  imports: [Anmeldedienst, Eingabe, Formular, Knopf, RouterLink, Sprachwahl],
  template: `
    <h2>{{ t('konto.titel') }}</h2>
    @if (anmeldung.person(); as person) {
      <p>
        {{ t('konto.angemeldetAls', { name: person.name, anmeldename: person.anmeldename }) }}
      </p>
    }
    <a routerLink="/einstellungen/angaben">{{ t('stammdaten.titel') }}</a>
    <a routerLink="/einstellungen/unterschrift">{{ t('unterschrift.titel') }}</a>
    @if (zurueckgesetzt()) {
      <p class="neben">{{ zurueckgesetzt() }}</p>
    }
    <p role="status" [class.hinweis]="meldung()">{{ t(meldung()) }}</p>
    <div class="knoepfe">
      <button type="button" app-knopf (click)="meldeAb()">
        {{ t('konto.abmelden') }}
      </button>
      <button
        type="button"
        app-knopf
        [attr.aria-expanded]="aendern()"
        (click)="aendern.set(!aendern())"
      >
        {{ t('konto.passwortAendern') }}
      </button>
    </div>
    @if (aendern()) {
      <form [app-formular]="aenderePasswort">
        <app-eingabe
          [titel]="t('konto.bisherigesPasswort')"
          feld="bisher"
          [passwort]="true"
          autocomplete="current-password"
        />
        <app-eingabe
          [titel]="t('konto.neuesPasswort')"
          feld="neu"
          [passwort]="true"
          autocomplete="new-password"
          [mindestens]="10"
          [hilfe]="t('konto.passwortHilfeGeraete', { mindestens: 10 })"
        />
        <button type="submit" app-knopf>{{ t('konto.neuesPasswortSpeichern') }}</button>
      </form>
    }
    <app-anmeldedienst />
    <app-sprachwahl />
  `,
  styleUrls: ['./abschnitt.css'],
})
export class MeinKonto {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly anmeldung = inject(Anmeldung);
  protected readonly aendern = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  protected readonly zurueckgesetzt = computed(() => {
    const zuletzt = this.anmeldung.person()?.passwortZurueckgesetzt;
    if (!zuletzt) {
      return undefined;
    }
    const zeitpunkt = this.texte.zeitpunkt(zuletzt.am);
    return zuletzt.von
      ? this.t('konto.zurueckgesetzt', { name: zuletzt.von, zeitpunkt })
      : this.t('konto.zurueckgesetztAmGeraet', { zeitpunkt });
  });

  protected async meldeAb() {
    try {
      await this.anmeldung.meldeAb();
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
  }

  protected readonly aenderePasswort = async (werte: Record<string, string>) => {
    await this.anmeldung.aenderePasswort(werte['bisher'], werte['neu']);
    this.aendern.set(false);
    this.meldung.set(angabe('konto.passwortGeaendert'));
  };
}
