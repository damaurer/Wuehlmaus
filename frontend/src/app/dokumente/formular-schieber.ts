import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  inject,
  input,
  model,
  output,
  viewChild,
} from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type SymbolName, Symbolbild } from '../bausteine/symbol';
import { Texte } from '../sprache/texte';
import { type Lage, breiter, verschiebe } from './formular-lage';

/** So weit rückt der Rahmen je Druck auf einen Pfeil, in Zehntausendsteln der Seite. */
const SCHRITT = 50;

const RICHTUNGEN: readonly { symbol: SymbolName; name: Schluessel; x: number; y: number }[] = [
  { symbol: 'links', name: 'formular.schieben.links', x: -SCHRITT, y: 0 },
  { symbol: 'hoch', name: 'formular.schieben.hoch', x: 0, y: -SCHRITT },
  { symbol: 'runter', name: 'formular.schieben.runter', x: 0, y: SCHRITT },
  { symbol: 'rechts', name: 'formular.schieben.rechts', x: SCHRITT, y: 0 },
];

/** Die Knöpfe, solange ein Feld auf dem Blatt seinen Platz sucht. Ziehen lässt es sich im Bild selbst. */
@Component({
  selector: 'app-formular-schieber',
  imports: [Eingabe, Formular, Knopf, Symbolbild],
  template: `
    <p #anleitung tabindex="-1">
      {{ name() ? t('formular.schieben', { feld: name()! }) : t('formular.schieben.eigenes') }}
    </p>
    <div class="knoepfe" role="group" [attr.aria-label]="t('formular.schieben.genau')">
      @for (eine of richtungen; track eine.symbol) {
        <button
          type="button"
          app-knopf
          class="pfeil"
          [attr.aria-label]="t(eine.name)"
          (click)="lage.set(verschiebe(lage(), eine.x, eine.y))"
        >
          <app-symbol [name]="eine.symbol" />
        </button>
      }
      <button type="button" app-knopf (click)="lage.set(breiter(lage(), -weite))">
        {{ t('formular.schieben.schmaler') }}
      </button>
      <button type="button" app-knopf (click)="lage.set(breiter(lage(), weite))">
        {{ t('formular.schieben.breiter') }}
      </button>
    </div>
    <form [app-formular]="speichere()">
      @if (!name()) {
        <app-eingabe feld="wert" [titel]="t('formular.eigenes')" [hoechstens]="2000" />
      }
      <button app-knopf art="haupt">{{ t('formular.schieben.fertig') }}</button>
      <button type="button" app-knopf (click)="abgebrochen.emit()">
        {{ t('allgemein.abbrechen') }}
      </button>
    </form>
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    :host {
      gap: 12px;
      padding: 12px;
      background: var(--farbe-auswahl);
      border: 1px solid var(--farbe-haupt);
      border-radius: var(--rundung);
    }
    p:focus {
      outline: none;
    }
    .pfeil {
      width: var(--bedienhoehe);
      padding: 0;
    }
  `,
})
export class FormularSchieber {
  protected readonly t = inject(Texte).t;

  /** Fehlt bei neuem Text. */
  readonly name = input<string>();
  readonly lage = model.required<Lage>();
  /** Für `app-formular`, das Fehler selbst zeigt. */
  readonly speichere = input.required<(werte: Record<string, string>) => Promise<void>>();
  readonly abgebrochen = output();

  protected readonly richtungen = RICHTUNGEN;
  protected readonly weite = 4 * SCHRITT;
  protected readonly verschiebe = verschiebe;
  protected readonly breiter = breiter;
  private readonly anleitung = viewChild.required<ElementRef<HTMLElement>>('anleitung');

  constructor() {
    // Der Knopf, mit dem es anfing, ist am Handy weit weg vom Blatt.
    afterNextRender(
      () => {
        const element = this.anleitung().nativeElement;
        element.focus({ preventScroll: true });
        element.scrollIntoView?.({ block: 'start' });
      },
      { injector: inject(Injector) },
    );
  }
}
