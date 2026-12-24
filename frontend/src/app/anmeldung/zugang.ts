import { Component, computed, inject } from '@angular/core';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Sprachwahl } from '../sprache/sprachwahl';
import { Texte } from '../sprache/texte';
import { Anmeldung } from './anmeldung';

/** Setzt am Gerät das Passwort eines Verwalters zurück, siehe docs/entwicklung.md. */
const BEFEHL = 'docker compose exec backend java -jar wuehlmaus.jar zugang-wiederherstellen';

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
  /** Umbrochen wird nur zwischen den Wörtern, sonst wäre „-jar“ beim Abtippen nicht zu erkennen. */
  protected readonly befehl = BEFEHL.split(' ');

  protected readonly zurueckgesetzt = computed(() => {
    const angabe = this.anmeldung.person()?.passwortZurueckgesetzt;
    if (!angabe) {
      return undefined;
    }
    const zeitpunkt = this.texte.zeitpunkt(angabe.am);
    return angabe.von
      ? this.t('anmeldung.zurueckgesetzt', { name: angabe.von, zeitpunkt })
      : this.t('anmeldung.zurueckgesetztAmGeraet', { zeitpunkt });
  });

  protected readonly richteEin = (werte: Record<string, string>) =>
    this.anmeldung.richteEin(werte['name'], werte['anmeldename'], werte['passwort']);

  protected readonly meldeAn = (werte: Record<string, string>) =>
    this.anmeldung.meldeAn(werte['anmeldename'], werte['passwort']);

  protected readonly aenderePasswort = (werte: Record<string, string>) =>
    this.anmeldung.aenderePasswort(werte['bisher'], werte['neu']);

  protected readonly meldeAb = () => this.anmeldung.meldeAb();
}
