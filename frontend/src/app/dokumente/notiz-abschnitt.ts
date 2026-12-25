import {
  Component,
  type ElementRef,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Notizfeld } from './notizfeld';

/** Der Text einer Notiz. Hier lässt er sich ändern, und die Notiz lässt sich löschen und zurückholen. */
@Component({
  selector: 'app-notiz-abschnitt',
  imports: [Formular, Knopf, Notizfeld],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('notiz.notiz') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    <div role="alert">
      @if (fehler(); as text) {
        <p class="hinweis">{{ t(text) }}</p>
      }
    </div>
    @if (geloescht()) {
      <button type="button" app-knopf (click)="stelleWiederHer()">
        {{ t('aktion.rueckgaengigMachen') }}
      </button>
    } @else if (bearbeitet()) {
      <form [app-formular]="speichere">
        <app-notizfeld [wert]="beginn()" />
        <button type="submit" app-knopf art="haupt">{{ t('allgemein.speichern') }}</button>
        <button type="button" app-knopf (click)="schliesse(undefined)">
          {{ t('allgemein.abbrechen') }}
        </button>
      </form>
    } @else {
      <p class="text" dir="auto">{{ text() }}</p>
      <div class="knoepfe">
        <button type="button" app-knopf (click)="bearbeite()">{{ t('notiz.aendern') }}</button>
        @if (loeschbar()) {
          <button type="button" app-knopf (click)="loesche()">{{ t('notiz.loeschen') }}</button>
        }
      </div>
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 12px;
      width: 100%;
    }
    .text {
      width: 100%;
      padding: 14px 16px;
      background: var(--farbe-flaeche);
      border-inline-start: 3px solid var(--farbe-haupt);
      white-space: pre-wrap;
      overflow-wrap: anywhere;
    }
    .neben:empty,
    [role='alert']:empty {
      display: none;
    }
    form {
      width: 100%;
    }
  `,
})
export class NotizAbschnitt {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  readonly text = input.required<string>();
  readonly loeschbar = input.required<boolean>();
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();
  /** Solange sie gelöscht ist, gibt es sonst nichts zu zeigen. */
  readonly entfernt = output<boolean>();

  protected readonly bearbeitet = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly geloescht = linkedSignal({ source: this.nummer, computation: () => false });
  /** So lautete die Notiz, als die Person zu schreiben begann. */
  protected readonly beginn = signal('');
  private readonly laeuft = signal(false);
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly fehler = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');

  protected bearbeite() {
    this.beginn.set(this.text());
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    this.bearbeitet.set(true);
  }

  protected schliesse(meldung: Angabe | undefined) {
    this.bearbeitet.set(false);
    this.zeige(meldung);
  }

  protected readonly speichere = async ({ text }: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/notizen/{nummer}', {
      pfad: { nummer: this.nummer() },
      inhalt: { bisher: this.beginn(), text },
    });
    this.veraltet.emit();
    this.schliesse(angabe('notiz.gespeichert'));
  };

  protected loesche() {
    return this.fuehreAus(async () => {
      await this.aenderung.sende('delete', '/api/dokumente/{nummer}', {
        pfad: { nummer: this.nummer() },
      });
      this.geloescht.set(true);
      this.entfernt.emit(true);
      this.zeige(angabe('notiz.geloescht'));
    });
  }

  protected stelleWiederHer() {
    return this.fuehreAus(async () => {
      await this.aenderung.sende('post', '/api/papierkorb/{nummer}/wiederherstellung', {
        pfad: { nummer: this.nummer() },
      });
      this.geloescht.set(false);
      this.entfernt.emit(false);
      this.veraltet.emit();
      this.zeige(angabe('notiz.wiederDa'));
    });
  }

  private zeige(meldung: Angabe | undefined) {
    this.meldung.set(meldung);
    // Der angetippte Knopf verschwindet.
    this.ueberschrift().nativeElement.focus();
  }

  private async fuehreAus(arbeit: () => Promise<void>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await arbeit();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }
}
