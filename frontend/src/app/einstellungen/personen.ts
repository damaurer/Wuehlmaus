import { Component, inject, signal } from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';

type Konto = components['schemas']['Konto'];

/** Konten verwalten, nur für den Verwalter. */
@Component({
  selector: 'app-personen',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './personen.html',
  styleUrl: './abschnitt.css',
})
export class Personen {
  private readonly aenderung = inject(Aenderung);
  protected readonly ich = inject(Anmeldung).person;
  protected readonly konten = lies('/api/personen');

  /** Welches Formular offen ist: die Id einer Person oder `neu`. */
  protected readonly offen = signal('');
  protected readonly meldung = signal('');

  protected oeffne(formular: string) {
    this.meldung.set('');
    this.offen.update((bisher) => (bisher === formular ? '' : formular));
  }

  protected readonly legeAn = async (werte: Record<string, string>) => {
    const { name, anmeldename, passwort } = werte;
    const rolle = werte['rolle'] as Konto['rolle'];
    await this.aenderung.sende('post', '/api/personen', {
      inhalt: { name, anmeldename, passwort, rolle },
    });
    this.fertig(`${name} kann sich jetzt anmelden und legt dabei ein eigenes Passwort fest.`);
  };

  protected setzeZurueck(konto: Konto) {
    return async (werte: Record<string, string>) => {
      await this.aenderung.sende('put', '/api/personen/{id}/passwort', {
        pfad: { id: konto.id },
        inhalt: { passwort: werte['passwort'] },
      });
      this.fertig(
        `Das Passwort von ${konto.name} ist zurückgesetzt. ${konto.name} ist überall abgemeldet und sieht bei der nächsten Anmeldung, dass du es warst.`,
      );
    };
  }

  protected async sperre(konto: Konto) {
    try {
      const pfad = { id: konto.id };
      if (konto.aktiv) {
        await this.aenderung.sende('put', '/api/personen/{id}/sperre', { pfad });
        this.fertig(`${konto.name} ist gesperrt und überall abgemeldet.`);
      } else {
        await this.aenderung.sende('delete', '/api/personen/{id}/sperre', { pfad });
        this.fertig(`${konto.name} kann sich wieder anmelden.`);
      }
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
  }

  private fertig(meldung: string) {
    this.offen.set('');
    this.meldung.set(meldung);
    this.konten.reload();
  }
}
