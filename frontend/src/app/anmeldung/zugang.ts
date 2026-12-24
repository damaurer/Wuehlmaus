import { Component, computed, inject } from '@angular/core';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Sprachwahl } from '../sprache/sprachwahl';
import { Texte } from '../sprache/texte';
import { Anmeldung } from './anmeldung';

/** Alles vor dem Menü: erstes Konto anlegen, anmelden, vorläufiges Passwort ersetzen. */
@Component({
  selector: 'app-zugang',
  imports: [Eingabe, Formular, Knopf, Sprachwahl],
  templateUrl: './zugang.html',
  styleUrl: './zugang.css',
})
export class Zugang {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly anmeldung = inject(Anmeldung);

  protected readonly zurueckgesetzt = computed(() => {
    const angabe = this.anmeldung.person()?.passwortZurueckgesetzt;
    return (
      angabe &&
      this.t('anmeldung.zurueckgesetzt', {
        name: angabe.von,
        zeitpunkt: this.texte.zeitpunkt(angabe.am),
      })
    );
  });

  protected readonly richteEin = (werte: Record<string, string>) =>
    this.anmeldung.richteEin(werte['name'], werte['anmeldename'], werte['passwort']);

  protected readonly meldeAn = (werte: Record<string, string>) =>
    this.anmeldung.meldeAn(werte['anmeldename'], werte['passwort']);

  protected readonly aenderePasswort = (werte: Record<string, string>) =>
    this.anmeldung.aenderePasswort(werte['bisher'], werte['neu']);

  protected readonly meldeAb = () => this.anmeldung.meldeAb();
}
