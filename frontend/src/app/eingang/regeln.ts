import { Component, type ElementRef, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Regel = components['schemas']['Einordnungsregel'];

const GEMEINSAM = 'gemeinsam';

/** Was die Wühlmaus aus Änderungen gelernt hat. Jeder kann die Regeln ändern und abschalten. */
@Component({
  selector: 'app-regeln',
  imports: [Formular, Knopf, RouterLink, Seite],
  templateUrl: './regeln.html',
  styleUrl: './regeln.css',
})
export class Regeln {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  protected readonly fehlertext = fehlertext;
  protected readonly gemeinsam = GEMEINSAM;
  protected readonly regeln = lies('/api/regeln');
  protected readonly personen = lies('/api/personen/namen');
  protected readonly kategorien = lies('/api/kategorien');

  /** Id der Regel, deren Formular offen ist. */
  protected readonly offen = signal('');
  protected readonly laeuft = signal(false);
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');

  /** Was sie verlangt. */
  protected aussage({ wirkung, kategorie, besitzer }: Regel): Angabe {
    if (wirkung === 'KATEGORIE') {
      return angabe('regel.kategorie', { kategorie: kategorie ?? '' });
    }
    return besitzer ? angabe('regel.besitzer', { name: besitzer }) : angabe('regel.gemeinsam');
  }

  protected oeffne(id: string) {
    this.vergiss();
    this.offen.update((bisher) => (bisher === id ? '' : id));
  }

  protected speichere(regel: Regel) {
    return async ({ kategorie, besitzer, alleArten }: Record<string, string>) => {
      await this.aenderung.sende('put', '/api/regeln/{id}', {
        pfad: { id: regel.id },
        inhalt: {
          kategorie,
          besitzer: besitzer && besitzer !== GEMEINSAM ? besitzer : undefined,
          gemeinsam: besitzer === GEMEINSAM || undefined,
          alleArten: alleArten !== undefined || undefined,
        },
      });
      this.fertig(angabe('regel.geaendert', { absender: regel.absender }));
    };
  }

  protected async schalte({ id, absender, zustand }: Regel) {
    if (this.laeuft()) {
      return;
    }
    const aktiv = zustand === 'ABGESCHALTET';
    this.laeuft.set(true);
    this.vergiss();
    try {
      await this.aenderung.sende('put', '/api/regeln/{id}/aktiv', {
        pfad: { id },
        inhalt: { aktiv },
      });
      this.fertig(angabe(aktiv ? 'regel.istAn' : 'regel.istAus', { absender }));
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      this.regeln.reload();
    } finally {
      this.laeuft.set(false);
    }
  }

  private fertig(ergebnis: Angabe) {
    this.vergiss();
    this.ergebnis.set(ergebnis);
    this.offen.set('');
    this.regeln.reload();
    // Das Formular verschwindet samt seinem Knopf.
    this.meldung().nativeElement.focus();
  }

  private vergiss() {
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
  }
}
