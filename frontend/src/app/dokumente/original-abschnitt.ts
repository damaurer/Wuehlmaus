import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { zurAuswahl } from '../ablageorte/orte';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { type Original, beschreibe, ortVon } from './original';

type Zustand = Original['zustand'];

/** Was eine Person selbst sagen kann. */
const WAHL: [Zustand, Schluessel][] = [
  ['BESTAETIGT', 'original.wahl.bestaetigt'],
  ['UNBEKANNT', 'original.wahl.unbekannt'],
  ['NUR_DIGITAL', 'original.wahl.nurDigital'],
  ['VERNICHTET', 'original.wahl.vernichtet'],
];

/** Wo das Original auf Papier liegt. Wer es hier angibt, bestätigt es damit. */
@Component({
  selector: 'app-original-abschnitt',
  imports: [Formular, Knopf, RouterLink],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('dokument.originalAufPapier') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    <p class="stand">{{ t(beschreibe(original())) }}</p>
    @if (original().bestaetigtAm; as am) {
      <p class="neben">
        {{ t('original.bestaetigtVon', { name: original().bestaetigtVon ?? '', tag: tag(am) }) }}
      </p>
    }
    @if (original().entliehenSeit; as seit) {
      <p class="neben">{{ t('original.entliehenSeit', { tag: kalendertag(seit) }) }}</p>
      @if (original().ort.length) {
        <p class="neben">{{ t('original.gehoertNach', { ort: ortVon(original()) }) }}</p>
      }
    }
    <div role="alert">
      @if (fehler(); as text) {
        <p class="hinweis">{{ t(text) }}</p>
      }
    </div>
    @if (original().fragen) {
      <p id="original-frage">{{ t('original.gibtEsAufPapier') }}</p>
      <div class="knoepfe" role="group" aria-labelledby="original-frage">
        <button type="button" app-knopf (click)="antworte('UNBEKANNT')">
          {{ t('original.ja') }}
        </button>
        <button type="button" app-knopf (click)="antworte('NUR_DIGITAL')">
          {{ t('original.nein') }}
        </button>
      </div>
    } @else {
      <div class="knoepfe">
        @if (fehltNoch()) {
          <button type="button" app-knopf (click)="antworte('BESTAETIGT', original().ortId)">
            {{ t('original.liegtDort') }}
          </button>
        }
        <button type="button" app-knopf [attr.aria-expanded]="offen()" (click)="oeffne()">
          {{ t(original().ort.length ? 'original.aendern' : 'original.angeben') }}
        </button>
      </div>
    }
    @if (offen()) {
      <form [app-formular]="speichere">
        <fieldset>
          <legend>{{ t('original.wahl') }}</legend>
          @for (eine of wahl; track eine[0]) {
            <label>
              <input
                type="radio"
                name="zustand"
                [value]="eine[0]"
                [checked]="zustand() === eine[0]"
                (change)="zustand.set(eine[0])"
              />
              {{ t(eine[1]) }}
            </label>
          }
        </fieldset>
        @if (zustand() === 'BESTAETIGT') {
          @if (orte.error(); as grund) {
            <p role="alert">{{ t(fehlertext(grund)) }}</p>
          }
          @if (orte.hasValue()) {
            @if (zurWahl().length) {
              <div class="feld">
                <label for="original-ort">{{ t('original.ort') }}</label>
                <select id="original-ort" name="ort" required>
                  <option value="">{{ t('original.ortWaehlen') }}</option>
                  @for (ort of zurWahl(); track ort.id) {
                    <option [value]="ort.id" [selected]="ort.id === original().ortId">
                      {{ ort.text }}
                    </option>
                  }
                </select>
              </div>
            } @else {
              <p>{{ t('original.keineOrte') }}</p>
            }
            <a routerLink="/ablageorte">{{ t('original.zuDenOrten') }}</a>
          }
        }
        <button type="submit" app-knopf>{{ t('allgemein.speichern') }}</button>
      </form>
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    .stand {
      font-weight: 500;
    }
    .neben:empty,
    [role='alert']:empty {
      display: none;
    }
    form {
      margin-top: 10px;
    }
    fieldset {
      margin: 0;
      padding: 0;
      border: 0;
    }
    legend {
      padding: 0;
      font-weight: 500;
    }
    fieldset label {
      display: flex;
      align-items: center;
      gap: 8px;
      min-height: var(--bedienhoehe);
    }
    input {
      flex: none;
      width: 20px;
      height: 20px;
      margin: 0;
      accent-color: var(--farbe-haupt);
    }
    .feld {
      display: flex;
      flex-direction: column;
      gap: 4px;
      width: 100%;
    }
    .feld label {
      font-weight: 500;
    }
    select {
      width: 100%;
      min-height: var(--bedienhoehe);
      padding: 0 10px;
      color: inherit;
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
    }
  `,
})
export class OriginalAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly tag = this.texte.tag;
  protected readonly kalendertag = this.texte.kalendertag;
  private readonly aenderung = inject(Aenderung);
  protected readonly beschreibe = beschreibe;
  protected readonly ortVon = ortVon;
  protected readonly fehlertext = fehlertext;
  protected readonly wahl = WAHL;

  readonly nummer = input.required<number>();
  readonly original = input.required<Original>();
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();

  /** Es gehört an einen Ort, und niemand hat gesagt, dass es dort liegt. */
  protected readonly fehltNoch = computed(() =>
    ['VORGESCHLAGEN', 'ZUGEWIESEN'].includes(this.original().zustand),
  );
  protected readonly offen = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly zustand = signal<Zustand>('BESTAETIGT');
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly fehler = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');

  /** Erst wenn jemand einen Ort wählen will. */
  protected readonly orte = lies('/api/orte', () => (this.offen() ? {} : undefined));
  protected readonly zurWahl = computed(() =>
    zurAuswahl(this.orte.hasValue() ? this.orte.value() : []),
  );

  protected oeffne() {
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    // Vorgeschlagenes und Zugewiesenes ist mit einem Tippen bestätigt.
    this.zustand.set('BESTAETIGT');
    this.offen.update((offen) => !offen);
  }

  protected readonly speichere = async ({ zustand, ort }: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/original', {
      pfad: { nummer: this.nummer() },
      inhalt: { zustand: zustand as Zustand, ort },
    });
    this.fehler.set(undefined);
    this.meldung.set(angabe('allgemein.gespeichert'));
    this.offen.set(false);
    this.veraltet.emit();
    // Der angetippte Knopf verschwindet.
    this.ueberschrift().nativeElement.focus();
  };

  protected async antworte(zustand: Zustand, ort?: string) {
    try {
      await this.speichere({ zustand, ...(ort && { ort }) });
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
