import {
  Component,
  type ElementRef,
  inject,
  input,
  linkedSignal,
  model,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { BleibendeDateien } from './bleibende-dateien';

/** Legt ein Dokument in den Papierkorb und holt es auf Wunsch gleich wieder zurück. */
@Component({
  selector: 'app-loesch-abschnitt',
  imports: [BleibendeDateien, Knopf, RouterLink],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('papierkorb.loeschen') }}</h2>
    <p role="status">{{ t(meldung()) }}</p>
    <div role="alert">
      @if (fehler(); as text) {
        <p class="hinweis">{{ t(text) }}</p>
      }
    </div>
    @if (geloescht()) {
      <div class="knoepfe">
        <button type="button" app-knopf (click)="stelleWiederHer()">
          {{ t('aktion.rueckgaengigMachen') }}
        </button>
        <a app-knopf routerLink="/dokumente/papierkorb">{{ t('sprung.papierkorb') }}</a>
      </div>
    } @else {
      <p class="neben">{{ t('papierkorb.vorher') }}</p>
      <app-bleibende-dateien [pfade]="bleibt()" />
      <button type="button" app-knopf (click)="loesche()">
        {{ t('papierkorb.inDenPapierkorb') }}
      </button>
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    :host {
      align-items: flex-start;
      gap: 12px;
      width: 100%;
    }
    [role='status']:empty,
    [role='alert']:empty {
      display: none;
    }
  `,
})
export class LoeschAbschnitt {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  /** Dateien, die auch danach liegen bleiben. */
  readonly bleibt = input.required<readonly string[]>();
  /** Solange es im Papierkorb liegt, gibt es sonst nichts zu zeigen. */
  readonly geloescht = model.required<boolean>();
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();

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

  protected loesche() {
    return this.fuehreAus(async () => {
      await this.aenderung.sende('delete', '/api/dokumente/{nummer}', {
        pfad: { nummer: this.nummer() },
      });
      this.geloescht.set(true);
      return angabe('papierkorb.darin');
    });
  }

  protected stelleWiederHer() {
    return this.fuehreAus(async () => {
      await this.aenderung.sende('post', '/api/papierkorb/{nummer}/wiederherstellung', {
        pfad: { nummer: this.nummer() },
      });
      this.geloescht.set(false);
      this.veraltet.emit();
      return angabe('papierkorb.wiederDa');
    });
  }

  private async fuehreAus(arbeit: () => Promise<Angabe>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      this.meldung.set(await arbeit());
      // Der angetippte Knopf verschwindet.
      this.ueberschrift().nativeElement.focus();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }
}
