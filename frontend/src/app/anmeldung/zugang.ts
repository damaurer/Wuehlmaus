import { Location, NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Sprachwahl } from '../sprache/sprachwahl';
import { Texte } from '../sprache/texte';
import { Anbieterergebnis } from './anbieterergebnis';
import { Anmeldung } from './anmeldung';

/**
 * Befehl am Gerät, siehe docs/entwicklung.md. Umbrochen wird nur zwischen den Wörtern, sonst wäre
 * „-jar“ beim Abtippen nicht zu erkennen.
 */
const befehl = (name: string) =>
  `docker compose exec backend java -jar wuehlmaus.jar ${name}`.split(' ');

/** Alles vor dem Menü: erstes Konto anlegen, anmelden, vorläufiges Passwort ersetzen. */
@Component({
  selector: 'app-zugang',
  imports: [Eingabe, Formular, Knopf, NgTemplateOutlet, Sprachwahl],
  templateUrl: './zugang.html',
  styleUrl: './zugang.css',
})
export class Zugang {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly anmeldung = inject(Anmeldung);
  private readonly adresse = inject(Location);
  private readonly anbieterergebnis = inject(Anbieterergebnis);
  protected readonly zugangWiederherstellen = befehl('zugang-wiederherstellen');
  protected readonly einrichtungscode = befehl('einrichtungscode');
  protected readonly haltBackendAn = 'docker compose stop backend'.split(' ');
  protected readonly spielZurueck =
    'docker compose run --rm backend sicherung-zurueckspielen'.split(' ');
  protected readonly starte = 'docker compose up --detach --wait'.split(' ');

  protected readonly ergebnis = computed(() =>
    this.t(this.anbieterergebnis.text, { name: this.anmeldung.anbieter()?.name ?? '' }),
  );

  /** Kein Aufruf der API: Der Browser verlässt die App und kommt danach zu dieser Seite zurück. */
  protected zumAnbieter() {
    const ziel = this.adresse.path() || '/';
    return `/api/anmeldung/anbieter?ziel=${encodeURIComponent(ziel)}`;
  }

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
    this.anmeldung.richteEin(werte['code'], werte['name'], werte['anmeldename'], werte['passwort']);

  protected readonly meldeAn = (werte: Record<string, string>) =>
    this.anmeldung.meldeAn(werte['anmeldename'], werte['passwort']);

  protected readonly aenderePasswort = (werte: Record<string, string>) =>
    this.anmeldung.aenderePasswort(werte['bisher'], werte['neu']);

  protected readonly meldeAb = () => this.anmeldung.meldeAb();
}
