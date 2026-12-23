import { Component, computed, inject, signal } from '@angular/core';
import { fehlertext } from '../api/api';
import { Anmeldung } from '../anmeldung/anmeldung';
import { zeitpunkt } from '../anmeldung/zeitpunkt';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';

/** Abmelden und das eigene Passwort ändern. */
@Component({
  selector: 'app-mein-konto',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <h2>Mein Konto</h2>
    @if (anmeldung.person(); as person) {
      <p>Angemeldet als {{ person.name }} ({{ person.anmeldename }})</p>
    }
    @if (zurueckgesetzt()) {
      <p class="neben">{{ zurueckgesetzt() }}</p>
    }
    <p role="status" [class.hinweis]="meldung()">{{ meldung() }}</p>
    <div class="knoepfe">
      <button type="button" app-knopf (click)="meldeAb()">Abmelden</button>
      <button
        type="button"
        app-knopf
        [attr.aria-expanded]="aendern()"
        (click)="aendern.set(!aendern())"
      >
        Passwort ändern
      </button>
    </div>
    @if (aendern()) {
      <form [app-formular]="aenderePasswort">
        <app-eingabe
          titel="Bisheriges Passwort"
          feld="bisher"
          [passwort]="true"
          autocomplete="current-password"
        />
        <app-eingabe
          titel="Neues Passwort"
          feld="neu"
          [passwort]="true"
          autocomplete="new-password"
          [mindestens]="10"
          hilfe="Mindestens 10 Zeichen. Deine anderen Geräte werden abgemeldet."
        />
        <button type="submit" app-knopf>Neues Passwort speichern</button>
      </form>
    }
  `,
  styleUrls: ['./abschnitt.css'],
})
export class MeinKonto {
  protected readonly anmeldung = inject(Anmeldung);
  protected readonly aendern = signal(false);
  protected readonly meldung = signal('');

  protected readonly zurueckgesetzt = computed(() => {
    const angabe = this.anmeldung.person()?.passwortZurueckgesetzt;
    return (
      angabe && `Zuletzt hat ${angabe.von} dein Passwort am ${zeitpunkt(angabe.am)} zurückgesetzt.`
    );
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
    this.meldung.set('Dein Passwort ist geändert.');
  };
}
