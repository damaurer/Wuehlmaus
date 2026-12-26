import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Eine Seite eines Formulars als Bild, mit einem Rahmen um das Feld, um das es gerade geht. */
@Component({
  selector: 'app-formular-seitenbild',
  imports: [Knopf],
  template: `
    @if (gescheitert() === adresse()) {
      <div class="fehler" role="alert">
        <p>{{ t('formular.bildFehlt') }}</p>
        <button type="button" app-knopf (click)="gescheitert.set('')">
          {{ t('allgemein.erneutVersuchen') }}
        </button>
      </div>
    } @else {
      <div class="blatt" [style.width.%]="breite()" [style.--hoehe]="hoehe()">
        <!-- Das vorige Bild bleibt stehen, bis das neue da ist. -->
        <img
          #bild
          [src]="adresse()"
          [alt]="titel()"
          (load)="hoehe.set(bild.naturalHeight / bild.naturalWidth)"
          (error)="gescheitert.set(adresse())"
        />
        @if (stelle(); as s) {
          <span
            #marke
            class="marke"
            [style.left.%]="s.links"
            [style.top.%]="s.oben"
            [style.width.%]="s.breite"
            [style.height.%]="s.hoehe"
          ></span>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
      flex: 1;
      min-width: 0;
      max-height: calc(100dvh - var(--leistenhoehe) - 96px);
      overflow: auto;
      background: var(--farbe-flaeche);
      border: 1px solid var(--farbe-linie);
    }
    /* Die Lage der Felder ist in jeder Sprache von links gemessen. */
    .blatt {
      direction: ltr;
      position: relative;
      aspect-ratio: 1 / var(--hoehe);
    }
    img {
      display: block;
      width: 100%;
      height: 100%;
    }
    .marke {
      position: absolute;
      box-sizing: content-box;
      margin: -4px;
      padding: 2px;
      border: 2px solid var(--farbe-haupt);
      border-radius: 4px;
      pointer-events: none;
    }
    .fehler {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 12px;
      padding: 24px;
    }
  `,
})
export class FormularSeitenbild {
  protected readonly t = inject(Texte).t;
  private readonly injector = inject(Injector);

  readonly adresse = input.required<string>();
  /** Für Vorleseprogramme. */
  readonly titel = input.required<string>();
  /** In Prozent des Platzes. */
  readonly breite = input(100);
  /** Links, oben, rechts, unten in Zehntausendsteln der Seite. */
  readonly markiert = input<readonly number[]>();

  protected readonly gescheitert = signal('');
  protected readonly hoehe = signal(1.414);
  protected readonly stelle = computed(() => {
    const lage = this.markiert();
    return (
      lage && {
        links: lage[0] / 100,
        oben: lage[1] / 100,
        breite: (lage[2] - lage[0]) / 100,
        hoehe: (lage[3] - lage[1]) / 100,
      }
    );
  });
  private readonly marke = viewChild<ElementRef<HTMLElement>>('marke');

  zeigeStelle() {
    afterNextRender(
      () => this.marke()?.nativeElement.scrollIntoView({ block: 'center', inline: 'center' }),
      { injector: this.injector },
    );
  }
}
