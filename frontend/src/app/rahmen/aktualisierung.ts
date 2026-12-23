import { DOCUMENT, Injectable, inject, signal } from '@angular/core';
import { SwUpdate } from '@angular/service-worker';

/** Meldet, wenn der Server eine neuere Oberfläche hat als die gerade geöffnete. */
@Injectable({ providedIn: 'root' })
export class Aktualisierung {
  private readonly update = inject(SwUpdate);
  private readonly dokument = inject(DOCUMENT);

  private readonly bereitIntern = signal(false);
  readonly bereit = this.bereitIntern.asReadonly();

  beobachte() {
    this.update.versionUpdates.subscribe((ereignis) => {
      if (ereignis.type === 'VERSION_READY') {
        this.bereitIntern.set(true);
      }
    });
    this.update.unrecoverable.subscribe(() => this.bereitIntern.set(true));
  }

  ladeNeu() {
    this.dokument.location.reload();
  }
}
