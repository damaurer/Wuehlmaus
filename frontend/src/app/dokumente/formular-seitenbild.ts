import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { type Lage, verschiebe } from './formular-lage';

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
      <!-- Mit der Tastatur geht es über die Knöpfe in app-formular-schieber. -->
      <div
        #blatt
        class="blatt"
        [class.schiebbar]="schiebbar()"
        [style.width.%]="breite()"
        [style.--hoehe]="hoehe()"
        (click)="tippe($event)"
      >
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
            (pointerdown)="fasseAn($event)"
            (pointermove)="ziehe($event)"
            (pointerup)="griff = undefined"
            (pointercancel)="griff = undefined"
            (click)="$event.stopPropagation()"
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
    .schiebbar {
      cursor: crosshair;
    }
    .schiebbar .marke {
      background: color-mix(in srgb, var(--farbe-haupt) 18%, transparent);
      cursor: move;
      pointer-events: auto;
      touch-action: none;
    }
    /* Mit dem Finger trifft man die schmale Zeile sonst kaum. */
    .schiebbar .marke::before {
      content: '';
      position: absolute;
      inset: -14px;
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
  readonly markiert = input<Lage>();

  /** Ob sich der Rahmen ziehen oder durch Tippen versetzen lässt. */
  readonly schiebbar = input(false);
  readonly verschoben = output<Lage>();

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

  private readonly blatt = viewChild<ElementRef<HTMLElement>>('blatt');

  /** Wo der Finger lag und wo der Rahmen war, solange jemand zieht. */
  protected griff?: { x: number; y: number; lage: Lage };

  /** Dort beginnt dann der Text, auf halber Höhe des Fingers. */
  protected tippe(ereignis: MouseEvent) {
    const lage = this.markiert();
    if (this.schiebbar() && lage) {
      const { x, y } = this.ort(ereignis);
      this.verschoben.emit(verschiebe(lage, x - lage[0], y - (lage[1] + lage[3]) / 2));
    }
  }

  protected fasseAn(ereignis: PointerEvent) {
    const lage = this.markiert();
    if (this.schiebbar() && lage) {
      ereignis.preventDefault();
      (ereignis.target as HTMLElement).setPointerCapture(ereignis.pointerId);
      this.griff = { ...this.ort(ereignis), lage };
    }
  }

  protected ziehe(ereignis: PointerEvent) {
    if (this.griff) {
      const { x, y } = this.ort(ereignis);
      this.verschoben.emit(verschiebe(this.griff.lage, x - this.griff.x, y - this.griff.y));
    }
  }

  private ort({ clientX, clientY }: MouseEvent) {
    const blatt = this.blatt()!.nativeElement.getBoundingClientRect();
    return {
      x: ((clientX - blatt.left) / blatt.width) * 10_000,
      y: ((clientY - blatt.top) / blatt.height) * 10_000,
    };
  }

  zeigeStelle() {
    afterNextRender(
      () => this.marke()?.nativeElement.scrollIntoView({ block: 'center', inline: 'center' }),
      { injector: this.injector },
    );
  }
}
