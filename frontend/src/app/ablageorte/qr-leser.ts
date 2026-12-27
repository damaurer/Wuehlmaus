import { Injectable } from '@angular/core';

/** Längste Seite in Pixeln. Auf einem großen Foto stört Rauschen, auf einem kleinen verschwimmt ein ferner Code. */
const VIDEO = [800];
const FOTO = [1600, 800, 400];

/** Nummer des Ablageorts auf einem Etikett. Unter welcher Adresse es gedruckt wurde, ist hier egal. */
export function nummerAus(inhalt: string) {
  const nummer = /^https?:\/\/[^/?#]+\/ablageorte\/(\d{1,15})$/.exec(inhalt)?.[1];
  return nummer === undefined ? undefined : Number(nummer);
}

/** Findet QR-Codes in Bildern. Das geschieht im Browser, kein Bild verlässt das Gerät. */
@Injectable({ providedIn: 'root' })
export class QrLeser {
  private readonly flaeche = document.createElement('canvas');

  async ausFoto(foto: Blob) {
    const bild = await createImageBitmap(foto);
    try {
      return await this.suche(bild, bild.width, bild.height, FOTO);
    } finally {
      bild.close();
    }
  }

  ausVideo(video: HTMLVideoElement) {
    return this.suche(video, video.videoWidth, video.videoHeight, VIDEO);
  }

  private async suche(
    bild: CanvasImageSource,
    breite: number,
    hoehe: number,
    groessen: readonly number[],
  ) {
    // Eigenes Paket, denn die meisten Ansichten brauchen es nicht.
    const { default: jsQR } = await import('jsqr');
    const stift = this.flaeche.getContext('2d', { willReadFrequently: true });
    if (!stift || !breite || !hoehe) {
      return undefined;
    }
    for (const groesse of groessen) {
      const massstab = Math.min(1, groesse / Math.max(breite, hoehe));
      const b = Math.max(1, Math.round(breite * massstab));
      const h = Math.max(1, Math.round(hoehe * massstab));
      this.flaeche.width = b;
      this.flaeche.height = h;
      stift.drawImage(bild, 0, 0, b, h);
      const fund = jsQR(stift.getImageData(0, 0, b, h).data, b, h, {
        inversionAttempts: 'dontInvert',
      });
      if (fund?.data) {
        return fund.data;
      }
    }
    return undefined;
  }
}
