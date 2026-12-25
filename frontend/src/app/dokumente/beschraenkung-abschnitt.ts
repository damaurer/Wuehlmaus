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
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { BeschraenkungFormular, type Sichtziel } from './beschraenkung-formular';
import { ordnerpfad } from './einordnung';

const DOKUMENT = '';

/** Wer ein Dokument sieht und wo das eingestellt ist. Ändern darf es, wer es sieht. */
@Component({
  selector: 'app-beschraenkung-abschnitt',
  imports: [BeschraenkungFormular, Knopf],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('beschraenkung.titel') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    @if (sichtbarkeit.error(); as grund) {
      <p role="alert">{{ t(fehlertext(grund)) }}</p>
    }
    @if (sichtbarkeit.hasValue()) {
      @let stand = sichtbarkeit.value();
      <p class="wer">
        {{
          stand.alle
            ? t('beschraenkung.alleSehen')
            : t('beschraenkung.nurSehen', { namen: aufzaehlung(stand.sehen) })
        }}
      </p>
      @if (stand.imEingang) {
        <p class="neben">{{ t('beschraenkung.imEingang') }}</p>
      }
      @if (gruende().length) {
        <ul>
          @for (grund of gruende(); track $index) {
            <li>{{ t(grund) }}</li>
          }
        </ul>
      }
      @if (stand.ausserhalb; as text) {
        <p class="neben">{{ t(text) }}</p>
      }
      <div role="alert">
        @if (fehler(); as text) {
          <p class="hinweis">{{ t(text) }}</p>
        }
      </div>
      <button type="button" app-knopf [attr.aria-expanded]="offen()" (click)="oeffne()">
        {{ t('beschraenkung.aendern') }}
      </button>
      @if (offen()) {
        @if (stand.ordner.length) {
          <div class="feld">
            <label for="beschraenkung-ziel">{{ t('beschraenkung.giltFuer') }}</label>
            <select id="beschraenkung-ziel" #wahl (change)="ebene.set(wahl.value)">
              <option value="" [selected]="!ebene()">{{ t('beschraenkung.nurDokument') }}</option>
              @for (eine of stand.ordner; track eine.ordner) {
                <option [value]="eine.ordner" [selected]="ebene() === eine.ordner">
                  {{ t('beschraenkung.ordner', { ordner: ordnerpfad(eine.pfad, t) }) }}
                </option>
              }
            </select>
          </div>
        }
        <app-beschraenkung-formular
          [ziel]="ziel()"
          [regel]="regel()!"
          (gespeichert)="gespeichert()"
          (veraltet)="ueberholt($event)"
        />
      }
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    .wer {
      font-weight: 500;
    }
    .neben:empty {
      display: none;
    }
    button {
      align-self: flex-start;
    }
    .feld {
      display: flex;
      flex-direction: column;
      gap: 4px;
      margin-top: 10px;
    }
    label {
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
export class BeschraenkungAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly aufzaehlung = this.texte.aufzaehlung;
  protected readonly fehlertext = fehlertext;
  protected readonly ordnerpfad = ordnerpfad;

  readonly nummer = input.required<number>();
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();

  protected readonly sichtbarkeit = lies('/api/dokumente/{nummer}/beschraenkung', () => ({
    pfad: { nummer: this.nummer() },
  }));
  private readonly personen = lies('/api/personen/namen');
  private readonly gruppen = lies('/api/gruppen/namen');

  protected readonly offen = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  /** Id des Ordners, für den es gelten soll, oder leer für das Dokument. */
  protected readonly ebene = linkedSignal({ source: this.nummer, computation: () => DOKUMENT });
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');

  protected readonly ziel = computed((): Sichtziel => {
    const ordner = this.ebene();
    return ordner ? { ordner } : { nummer: this.nummer() };
  });
  protected readonly regel = computed(() => {
    const stand = this.sichtbarkeit.value();
    return stand?.ordner.find(({ ordner }) => ordner === this.ebene())?.regel ?? stand?.regel;
  });

  /** Was am Dokument und in den Ordnern darüber eingestellt ist. */
  protected readonly gruende = computed((): Angabe[] => {
    const stand = this.sichtbarkeit.hasValue() ? this.sichtbarkeit.value() : undefined;
    if (!stand) {
      return [];
    }
    return [
      ...(stand.regel.beschraenkt
        ? [angabe('beschraenkung.durchDokument', { namen: this.namen(stand.regel) })]
        : []),
      ...stand.ordner
        .filter(({ regel }) => regel.beschraenkt)
        .map(({ pfad, regel }) =>
          angabe('beschraenkung.durchOrdner', {
            ordner: ordnerpfad(pfad, this.t),
            namen: this.namen(regel),
          }),
        ),
    ];
  });

  /** Etwas anderes am Dokument hat sich geändert, zum Beispiel sein Ordner. */
  ladeNeu() {
    this.ebene.set(DOKUMENT);
    this.offen.set(false);
    this.sichtbarkeit.reload();
  }

  protected oeffne() {
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    this.ebene.set(DOKUMENT);
    this.offen.update((offen) => !offen);
  }

  protected gespeichert() {
    this.meldung.set(angabe('beschraenkung.gespeichert'));
    this.fehler.set(undefined);
    this.veraltet.emit();
    // Der angetippte Knopf verschwindet.
    this.ueberschrift().nativeElement.focus();
  }

  protected ueberholt(grund: Angabe) {
    this.meldung.set(undefined);
    this.fehler.set(grund);
    this.veraltet.emit();
  }

  private namen({ personen, gruppen }: components['schemas']['Sichtregel']) {
    const bekannte = [
      ...(this.personen.hasValue() ? this.personen.value() : []).filter(({ id }) =>
        personen.includes(id),
      ),
      ...(this.gruppen.hasValue() ? this.gruppen.value() : []).filter(({ id }) =>
        gruppen.includes(id),
      ),
    ];
    return this.aufzaehlung(bekannte.map(({ name }) => name));
  }
}
