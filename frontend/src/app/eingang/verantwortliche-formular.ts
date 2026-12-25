import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, input, linkedSignal, output, signal } from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Personenauswahl } from '../dokumente/personenauswahl';
import { type Angabe, Texte } from '../sprache/texte';

/** Ein Ordner oder eine Art von Dokumenten. */
export interface Ziel {
  readonly art: 'ordner' | 'arten';
  readonly id: string;
}

/**
 * Legt fest, wer sich um einen Ordner oder eine Art kümmert. Hat jemand davon keinen Zugriff, sagt es das Backend,
 * und erst der nächste Tipp auf den Knopf speichert.
 */
@Component({
  selector: 'app-verantwortliche-formular',
  imports: [Formular, Knopf, Personenauswahl],
  template: `
    <form [app-formular]="speichere">
      <p class="frage">{{ t('verantwortung.wer', { ziel: name() }) }}</p>
      <app-personenauswahl [auswahl]="entwurf()" (geaendert)="waehle($event)" />
      <p class="neben">{{ t('verantwortung.niemand') }}</p>
      <button type="submit" app-knopf>
        {{ t(nachgefragt() ? 'verantwortung.trotzdem' : 'verantwortung.speichern') }}
      </button>
      <button type="button" app-knopf (click)="abgebrochen.emit()">
        {{ t('verantwortung.abbrechen') }}
      </button>
    </form>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
    .frage {
      font-weight: 600;
    }
    .neben {
      color: var(--farbe-nebentext);
      font-size: 0.9375rem;
    }
  `,
})
export class VerantwortlicheFormular {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly ziel = input.required<Ziel>();
  readonly name = input.required<string>();
  /** Wie es gerade eingestellt ist. */
  readonly regel = input.required<components['schemas']['Verantwortungsregel']>();
  readonly gespeichert = output();
  readonly abgebrochen = output();
  /** Jemand war schneller. Was zu sehen ist, stimmt nicht mehr. */
  readonly veraltet = output<Angabe>();

  protected readonly entwurf = linkedSignal(() => this.regel());
  /** Die Person hat gelesen, wer nichts davon hat. */
  protected readonly nachgefragt = signal(false);

  protected waehle(wahl: Partial<components['schemas']['Verantwortungsregel']>) {
    this.entwurf.update((bisher) => ({ ...bisher, ...wahl }));
    this.nachgefragt.set(false);
  }

  protected readonly speichere = async () => {
    const { art, id } = this.ziel();
    const angaben = {
      pfad: { id },
      inhalt: {
        vorher: this.regel(),
        nachher: this.entwurf(),
        bestaetigt: this.nachgefragt() || undefined,
      },
    };
    try {
      await (art === 'ordner'
        ? this.aenderung.sende('put', '/api/verantwortliche/ordner/{id}', angaben)
        : this.aenderung.sende('put', '/api/verantwortliche/arten/{id}', angaben));
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 412) {
        this.veraltet.emit(fehlertext(fehler));
        return;
      }
      this.nachgefragt.set(fehler instanceof HttpErrorResponse && fehler.status === 409);
      throw fehler;
    }
    this.gespeichert.emit();
  };
}
