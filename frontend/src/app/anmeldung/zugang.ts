import { Component, computed, inject } from '@angular/core';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Anmeldung } from './anmeldung';
import { zeitpunkt } from './zeitpunkt';

/** Alles vor dem Menü: erstes Konto anlegen, anmelden, vorläufiges Passwort ersetzen. */
@Component({
  selector: 'app-zugang',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './zugang.html',
  styleUrl: './zugang.css',
})
export class Zugang {
  protected readonly anmeldung = inject(Anmeldung);

  protected readonly zurueckgesetzt = computed(() => {
    const angabe = this.anmeldung.person()?.passwortZurueckgesetzt;
    return angabe && `${angabe.von} hat dein Passwort am ${zeitpunkt(angabe.am)} zurückgesetzt.`;
  });

  protected readonly richteEin = (werte: Record<string, string>) =>
    this.anmeldung.richteEin(werte['name'], werte['anmeldename'], werte['passwort']);

  protected readonly meldeAn = (werte: Record<string, string>) =>
    this.anmeldung.meldeAn(werte['anmeldename'], werte['passwort']);

  protected readonly aenderePasswort = (werte: Record<string, string>) =>
    this.anmeldung.aenderePasswort(werte['bisher'], werte['neu']);

  protected readonly meldeAb = () => this.anmeldung.meldeAb();
}
