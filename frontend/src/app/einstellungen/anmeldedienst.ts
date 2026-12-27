import { Component, computed, inject, signal } from '@angular/core';
import { Anbieterergebnis } from '../anmeldung/anbieterergebnis';
import { Anmeldung } from '../anmeldung/anmeldung';
import { fehlertext } from '../api/api';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

/** Das eigene Konto mit dem fremden Anmeldedienst verknüpfen oder davon lösen. Ohne Dienst ist hier nichts. */
@Component({
  selector: 'app-anmeldedienst',
  imports: [Eingabe, Formular, Knopf],
  template: `
    @if (anmeldung.anbieter(); as anbieter) {
      <h3>{{ t('anbieter.titel', { name: anbieter.name }) }}</h3>
      <p role="status" [class.hinweis]="meldung()">{{ t(meldung()) }}</p>
      @if (seit(); as zeitpunkt) {
        <p>{{ t('anbieter.verknuepftSeit', { name: anbieter.name, zeitpunkt }) }}</p>
        <button type="button" app-knopf (click)="trenne()">{{ t('anbieter.trennen') }}</button>
      } @else {
        <p>{{ t('anbieter.erklaerung', { name: anbieter.name }) }}</p>
        @if (offen()) {
          <form [app-formular]="verknuepfe">
            <app-eingabe
              [titel]="t('konto.passwort')"
              feld="passwort"
              [passwort]="true"
              autocomplete="current-password"
            />
            <button type="submit" app-knopf>
              {{ t('anbieter.weiterZu', { name: anbieter.name }) }}
            </button>
          </form>
        } @else {
          <button type="button" app-knopf (click)="offen.set(true)">
            {{ t('anbieter.verknuepfen', { name: anbieter.name }) }}
          </button>
        }
      }
    }
  `,
  styleUrl: './abschnitt.css',
})
export class Anmeldedienst {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly anmeldung = inject(Anmeldung);
  private readonly ergebnis = inject(Anbieterergebnis).text;

  protected readonly offen = signal(false);
  private readonly eigeneMeldung = signal<Angabe | undefined>(undefined);
  protected readonly meldung = computed(
    () =>
      this.eigeneMeldung() ??
      (this.ergebnis && angabe(this.ergebnis, { name: this.anmeldung.anbieter()?.name ?? '' })),
  );

  protected readonly seit = computed(() => {
    const am = this.anmeldung.anbieter()?.verknuepftAm;
    return am && this.texte.zeitpunkt(am);
  });

  protected readonly verknuepfe = (werte: Record<string, string>) =>
    this.anmeldung.verknuepfe(werte['passwort']);

  protected async trenne() {
    try {
      await this.anmeldung.trenne();
      this.offen.set(false);
      this.eigeneMeldung.set(angabe('anbieter.getrennt'));
    } catch (fehler) {
      this.eigeneMeldung.set(fehlertext(fehler));
    }
  }
}
