import {
  Component,
  DOCUMENT,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { stelleFrei } from './unterschrift-bild';
import { UnterschriftFeld } from './unterschrift-feld';

/** Größer braucht es auch gedruckt nicht zu sein. */
const BREITE_HOECHSTENS = 1200;

/** Falls ein Bild danach noch zu groß ist. Das Backend nimmt 500 000 Bytes, in Base64 ein Drittel mehr. */
const BREITE_KLEIN = 700;
const ZEICHEN_HOECHSTENS = 660_000;

/** Die eigene Unterschrift hinterlegen, ansehen und löschen. */
@Component({
  selector: 'app-unterschrift',
  imports: [Knopf, RouterLink, Seite, UnterschriftFeld],
  templateUrl: './unterschrift.html',
  styleUrls: ['../ueberblick/ueberblick.css', './unterschrift.css'],
})
export class Unterschrift {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);
  private readonly dokument = inject(DOCUMENT);

  protected readonly fehlertext = fehlertext;
  protected readonly daten = lies('/api/unterschrift');
  protected readonly stand = computed(() =>
    this.daten.hasValue() ? this.daten.value().stand : undefined,
  );
  protected readonly verwendungen = computed(() =>
    this.daten.hasValue() ? this.daten.value().verwendungen : [],
  );
  /** Nach jedem Ersetzen eine neue Adresse. */
  protected readonly bild = computed(
    () =>
      `/api/unterschrift/bild?ngsw-bypass&stand=${encodeURIComponent(this.stand()?.seit ?? '')}`,
  );

  protected readonly art = signal<'ZEICHNEN' | 'HOCHLADEN'>('ZEICHNEN');
  /** Was gleich gespeichert wird, als Adresse mit dem ganzen Bild darin. */
  protected readonly entwurf = signal<string | undefined>(undefined);
  protected readonly gefragt = signal(false);
  protected readonly laeuft = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');
  private readonly rueckfrage = viewChild<ElementRef<HTMLElement>>('rueckfrage');
  private readonly feld = viewChild(UnterschriftFeld);

  protected waehle(art: 'ZEICHNEN' | 'HOCHLADEN') {
    this.art.set(art);
    this.entwurf.set(undefined);
    this.fehler.set(undefined);
  }

  protected gezeichnet(flaeche: HTMLCanvasElement | undefined) {
    this.meldung.set(undefined);
    this.entwurf.set(flaeche?.toDataURL('image/png'));
  }

  protected async nimm(auswahl: HTMLInputElement) {
    const datei = auswahl.files?.[0];
    auswahl.value = '';
    if (!datei) {
      return;
    }
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    this.entwurf.set(undefined);
    let bild: ImageBitmap;
    try {
      bild = await createImageBitmap(datei);
    } catch {
      this.fehler.set(angabe('unterschrift.fehler.bildNichtLesbar'));
      return;
    }
    let fertig = this.freigestellt(bild, BREITE_HOECHSTENS);
    if (fertig && fertig.length > ZEICHEN_HOECHSTENS) {
      fertig = this.freigestellt(bild, BREITE_KLEIN);
    }
    bild.close();
    if (fertig) {
      this.entwurf.set(fertig);
    } else {
      this.fehler.set(angabe('unterschrift.fehler.unbrauchbar'));
    }
  }

  private freigestellt(bild: ImageBitmap, hoechstens: number) {
    const massstab = Math.min(1, hoechstens / Math.max(bild.width, bild.height));
    const [breite, hoehe] = [bild.width, bild.height].map((laenge) =>
      Math.max(1, Math.round(laenge * massstab)),
    );
    const stift = this.flaeche(breite, hoehe);
    // Durchsichtiges zählt als Papier.
    stift.fillStyle = '#fff';
    stift.fillRect(0, 0, breite, hoehe);
    stift.drawImage(bild, 0, 0, breite, hoehe);
    const punkte = stift.getImageData(0, 0, breite, hoehe);
    const schrift = stelleFrei(punkte);
    if (!schrift) {
      return undefined;
    }
    const ziel = this.flaeche(schrift.breite, schrift.hoehe);
    ziel.putImageData(punkte, -schrift.links, -schrift.oben);
    return ziel.canvas.toDataURL('image/png');
  }

  private flaeche(breite: number, hoehe: number) {
    const flaeche = this.dokument.createElement('canvas');
    flaeche.width = breite;
    flaeche.height = hoehe;
    return flaeche.getContext('2d', { willReadFrequently: true })!;
  }

  protected speichere() {
    const bild = this.entwurf()!.split(',')[1];
    return this.sende(async () => {
      await this.aenderung.sende('put', '/api/unterschrift', { inhalt: { bild } });
      this.feld()?.leere();
      this.entwurf.set(undefined);
    }, angabe('unterschrift.gemeldet.hinterlegt'));
  }

  protected frage() {
    this.gefragt.set(true);
    this.fokussiere(() => this.rueckfrage()?.nativeElement);
  }

  protected brichAb() {
    this.gefragt.set(false);
    this.fokussiere(() => this.dokument.getElementById('unterschrift-loeschen'));
  }

  protected loesche() {
    return this.sende(async () => {
      await this.aenderung.sende('delete', '/api/unterschrift', {});
      this.gefragt.set(false);
    }, angabe('unterschrift.gemeldet.geloescht'));
  }

  private async sende(aufruf: () => Promise<void>, meldung: Angabe) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    try {
      await aufruf();
      this.daten.reload();
      this.meldung.set(meldung);
      // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
      this.fokussiere(() => this.gemeldet()?.nativeElement);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  private fokussiere(ziel: () => HTMLElement | null | undefined) {
    afterNextRender(() => ziel()?.focus(), { injector: this.injector });
  }
}
