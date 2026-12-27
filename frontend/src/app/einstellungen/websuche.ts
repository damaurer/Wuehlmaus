import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, linkedSignal, output, signal } from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Anbieter = components['schemas']['NeueWebsuche']['anbieter'];

/** Die Adresse des Containers aus `deploy/compose.yaml`. */
const EIGENE = 'http://websuche:8080';

/** Die Websuche einstellen und ausprobieren, nur für den Verwalter. */
@Component({
  selector: 'app-websuche',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './websuche.html',
  styleUrls: ['./abschnitt.css', './websuche.css'],
})
export class Websuche {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  protected readonly stand = lies('/api/websuche');

  /** Die Websuche wurde eingestellt oder ausgeschaltet. */
  readonly geaendert = output();

  protected readonly eigene = EIGENE;
  protected readonly offen = signal(false);
  protected readonly ausschalten = signal(false);
  protected readonly probiert = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  /** Das Backend verlangt eine Bestätigung, weil Suchtexte das Heimnetz verlassen. */
  protected readonly ausserhalb = signal(false);

  protected readonly aktuell = computed(() =>
    this.stand.hasValue() && this.stand.value().anbieter ? this.stand.value() : undefined,
  );
  protected readonly anbieter = linkedSignal<Anbieter>(() => this.aktuell()?.anbieter ?? 'SEARXNG');

  protected oeffne() {
    this.meldung.set(undefined);
    this.ausserhalb.set(false);
    this.ausschalten.set(false);
    this.anbieter.set(this.aktuell()?.anbieter ?? 'SEARXNG');
    this.offen.update((offen) => !offen);
  }

  protected waehle(anbieter: Anbieter) {
    this.anbieter.set(anbieter);
    this.ausserhalb.set(false);
  }

  protected eingabeGeaendert(ereignis: Event) {
    if ((ereignis.target as HTMLInputElement).name === 'adresse') {
      this.ausserhalb.set(false);
    }
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    try {
      await this.aenderung.sende('put', '/api/websuche', {
        inhalt: {
          anbieter: this.anbieter(),
          adresse: werte['adresse'],
          schluessel: werte['schluessel'] || undefined,
          bestaetigt: werte['bestaetigt'] === 'ja',
        },
      });
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 409) {
        this.ausserhalb.set(true);
      }
      throw fehler;
    }
    this.fertig(angabe('websuche.gespeichert'));
  };

  protected async probiere() {
    if (this.probiert()) {
      return;
    }
    this.probiert.set(true);
    this.meldung.set(angabe('websuche.probiertGerade'));
    try {
      const { treffer } = await this.aenderung.sende('post', '/api/websuche/probe', {});
      this.meldung.set(angabe('websuche.probiert', { treffer }));
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.probiert.set(false);
      this.stand.reload();
    }
  }

  protected async schalteAus() {
    try {
      await this.aenderung.sende('delete', '/api/websuche', {});
      this.fertig(angabe('websuche.entfernt'));
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
  }

  private fertig(meldung: Angabe) {
    this.offen.set(false);
    this.ausschalten.set(false);
    this.ausserhalb.set(false);
    this.meldung.set(meldung);
    this.stand.reload();
    this.geaendert.emit();
  }
}
