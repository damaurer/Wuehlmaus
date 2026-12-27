import {
  Component,
  DestroyRef,
  type ElementRef,
  afterNextRender,
  inject,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { QrLeser, nummerAus } from './qr-leser';

const PAUSE_MS = 150;

/**
 * Liest das Etikett eines Ablageorts mit der Kamera. Browser geben sie nur über HTTPS frei, sonst und ohne Erlaubnis
 * geht es mit einem Foto.
 */
@Component({
  selector: 'app-etikett-leser',
  template: `
    <p>
      {{ t(laeuft() ? 'etikett.vorKamera' : ohneKamera() ? 'etikett.keineKamera' : undefined) }}
    </p>
    <video #video playsinline muted aria-hidden="true" [hidden]="!laeuft()"></video>
    <label>
      {{ t('etikett.foto') }}
      <input #foto type="file" accept="image/*" capture="environment" (change)="liesFoto(foto)" />
    </label>
    <p role="status">{{ t(meldung()) }}</p>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 8px;
      width: 100%;
      max-width: 28rem;
    }
    video {
      width: 100%;
      max-height: 60vh;
      background: var(--farbe-flaeche);
      border-radius: var(--rundung);
      object-fit: cover;
    }
    [hidden],
    p:empty {
      display: none;
    }
    label {
      display: flex;
      flex-direction: column;
      gap: 4px;
      font-weight: 500;
    }
    input {
      width: 100%;
      min-height: var(--bedienhoehe);
      font: inherit;
    }
  `,
})
export class EtikettLeser {
  protected readonly t = inject(Texte).t;
  private readonly leser = inject(QrLeser);

  /** Nummer des Ablageorts. Ob es ihn noch gibt, prüft, wer sie bekommt. */
  readonly gelesen = output<number>();

  protected readonly laeuft = signal(false);
  protected readonly ohneKamera = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly video = viewChild.required<ElementRef<HTMLVideoElement>>('video');
  private strom?: MediaStream;
  private beendet = false;

  constructor() {
    afterNextRender(() => void this.starte());
    inject(DestroyRef).onDestroy(() => this.halteAn());
  }

  protected async liesFoto(feld: HTMLInputElement) {
    const foto = feld.files?.[0];
    if (!foto) {
      return;
    }
    this.meldung.set(angabe('etikett.wirdGelesen'));
    // Kein Bild oder ein Format, das der Browser nicht kennt, ist dasselbe wie ein Foto ohne Etikett.
    const inhalt = await this.leser.ausFoto(foto).catch(() => undefined);
    // Sonst meldet der Browser dasselbe Foto kein zweites Mal.
    feld.value = '';
    if (inhalt === undefined) {
      this.meldung.set(angabe('etikett.nichtGefunden'));
    } else {
      this.melde(inhalt);
    }
  }

  private async starte() {
    try {
      // Ohne HTTPS fehlt mediaDevices ganz.
      const strom = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'environment' },
      });
      this.strom = strom;
      if (this.beendet) {
        this.halteAn();
        return;
      }
      const video = this.video().nativeElement;
      video.srcObject = strom;
      await video.play();
      this.laeuft.set(true);
    } catch {
      this.schalteKameraAus();
      this.ohneKamera.set(true);
      return;
    }
    while (!this.beendet) {
      const inhalt = await this.leser.ausVideo(this.video().nativeElement).catch(() => undefined);
      if (inhalt !== undefined && this.melde(inhalt)) {
        return;
      }
      await new Promise((weiter) => setTimeout(weiter, PAUSE_MS));
    }
  }

  /** @returns ob es ein Etikett war */
  private melde(inhalt: string) {
    if (this.beendet) {
      return true;
    }
    const nummer = nummerAus(inhalt);
    if (nummer === undefined) {
      this.meldung.set(angabe('etikett.fremd'));
      return false;
    }
    this.halteAn();
    this.gelesen.emit(nummer);
    return true;
  }

  private halteAn() {
    this.beendet = true;
    this.schalteKameraAus();
  }

  /** Auch das Licht an der Kamera geht dann aus. */
  private schalteKameraAus() {
    this.strom?.getTracks().forEach((spur) => spur.stop());
    this.laeuft.set(false);
  }
}
