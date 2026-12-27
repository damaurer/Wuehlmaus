import { Component, type ElementRef, inject, output, signal, viewChild } from '@angular/core';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Punkte der Zeichenfläche je Punkt auf dem Bildschirm. Gedruckt wirkt es sonst kantig. */
const DICHTE = 3;

const STRICH = 2.6;

/** Wie das Blau, mit dem die Wühlmaus auf Papierformulare schreibt */
const FARBE = '#14286e';

interface Punkt {
  x: number;
  y: number;
}

/** Ein Feld zum Unterschreiben mit Finger, Stift oder Maus. */
@Component({
  selector: 'app-unterschrift-feld',
  imports: [Knopf],
  template: `
    <p class="neben" id="zeichnen-hilfe">{{ t('unterschrift.zeichnen.hilfe') }}</p>
    <canvas
      #flaeche
      role="img"
      [attr.aria-label]="t('unterschrift.zeichnen.feld')"
      aria-describedby="zeichnen-hilfe"
      (pointerdown)="beginne($event)"
      (pointermove)="ziehe($event)"
      (pointerup)="hoereAuf()"
      (pointercancel)="hoereAuf()"
    ></canvas>
    <button type="button" app-knopf [disabled]="leer()" (click)="leere()">
      {{ t('unterschrift.zeichnen.leeren') }}
    </button>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 12px;
      width: 100%;
    }
    .neben {
      color: var(--farbe-nebentext);
      font-size: 0.9375rem;
    }
    /* Papier ist auch im dunklen Design weiß. Die Linie zeigt, wo die Schrift steht. */
    canvas {
      width: 100%;
      max-width: 560px;
      aspect-ratio: 5 / 2;
      background: linear-gradient(#9a9a9a, #9a9a9a) 50% 76% / 88% 1px no-repeat #fff;
      border: 1px solid var(--farbe-linie);
      border-radius: var(--rundung);
      cursor: crosshair;
      touch-action: none;
    }
    button:disabled {
      opacity: 0.45;
      cursor: default;
    }
  `,
})
export class UnterschriftFeld {
  protected readonly t = inject(Texte).t;

  /** Das Gezeichnete, sooft der Stift absetzt. Leer nach „Noch einmal“. */
  readonly gezeichnet = output<HTMLCanvasElement | undefined>();

  protected readonly leer = signal(true);
  private readonly flaeche = viewChild.required<ElementRef<HTMLCanvasElement>>('flaeche');
  private vorige?: Punkt;
  private mitte?: Punkt;

  protected beginne(ereignis: PointerEvent) {
    if (!ereignis.isPrimary || ereignis.button !== 0) {
      return;
    }
    ereignis.preventDefault();
    const flaeche = this.flaeche().nativeElement;
    flaeche.setPointerCapture(ereignis.pointerId);
    if (this.leer()) {
      // Erst jetzt steht fest, wie groß das Feld ist. Danach darf es sich nicht mehr ändern, sonst wäre alles weg.
      flaeche.width = flaeche.clientWidth * DICHTE;
      flaeche.height = flaeche.clientHeight * DICHTE;
      this.leer.set(false);
    }
    this.vorige = this.mitte = this.ort(ereignis);
    this.zeichne(this.vorige);
  }

  protected ziehe(ereignis: PointerEvent) {
    if (this.vorige && ereignis.isPrimary) {
      const alle = ereignis.getCoalescedEvents?.() ?? [];
      for (const eines of alle.length ? alle : [ereignis]) {
        this.zeichne(this.ort(eines));
      }
    }
  }

  protected hoereAuf() {
    if (this.vorige) {
      this.vorige = this.mitte = undefined;
      this.gezeichnet.emit(this.flaeche().nativeElement);
    }
  }

  leere() {
    const flaeche = this.flaeche().nativeElement;
    flaeche.getContext('2d')?.clearRect(0, 0, flaeche.width, flaeche.height);
    this.leer.set(true);
    this.gezeichnet.emit(undefined);
  }

  /** Von Mitte zu Mitte in einem Bogen, sonst sähe schnelles Schreiben eckig aus. */
  private zeichne(bis: Punkt) {
    const stift = this.flaeche().nativeElement.getContext('2d');
    if (!stift || !this.vorige || !this.mitte) {
      return;
    }
    const mitte = { x: (this.vorige.x + bis.x) / 2, y: (this.vorige.y + bis.y) / 2 };
    stift.strokeStyle = FARBE;
    stift.lineWidth = STRICH * this.massstab();
    stift.lineCap = stift.lineJoin = 'round';
    stift.beginPath();
    stift.moveTo(this.mitte.x, this.mitte.y);
    stift.quadraticCurveTo(this.vorige.x, this.vorige.y, mitte.x, mitte.y);
    stift.stroke();
    this.vorige = bis;
    this.mitte = mitte;
  }

  private massstab() {
    const flaeche = this.flaeche().nativeElement;
    return flaeche.width / flaeche.clientWidth;
  }

  private ort({ clientX, clientY }: PointerEvent): Punkt {
    const { left, top } = this.flaeche().nativeElement.getBoundingClientRect();
    return { x: (clientX - left) * this.massstab(), y: (clientY - top) * this.massstab() };
  }
}
