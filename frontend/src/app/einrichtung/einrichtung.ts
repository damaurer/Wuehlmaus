import {
  Component,
  ElementRef,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Symbolbild } from '../bausteine/symbol';
import { Personen } from '../einstellungen/personen';
import { Sicherung } from '../einstellungen/sicherung';
import { Sprachmodell } from '../einstellungen/sprachmodell';
import { Sprachwahl } from '../sprache/sprachwahl';
import { type Angabe, Texte } from '../sprache/texte';
import { Geraetepruefung } from './geraetepruefung';
import { type Art, SCHRITTNAMEN } from './schritte';

type Fortschritt = components['schemas']['Fortschritt'];

const NACHSEHEN = 5_000;

/**
 * Führt den Verwalter nach dem ersten Konto durch alles, was einzustellen ist. Die Schritte sind dieselben
 * Ansichten wie in den Einstellungen. Der Stand steht im Backend und übersteht Neuladen und Neustart.
 */
@Component({
  selector: 'app-einrichtung',
  imports: [Geraetepruefung, Knopf, Personen, Sicherung, Sprachmodell, Sprachwahl, Symbolbild],
  templateUrl: './einrichtung.html',
  styleUrl: './einrichtung.css',
})
export class Einrichtung {
  protected readonly t = inject(Texte).t;
  private readonly anmeldung = inject(Anmeldung);
  private readonly aenderung = inject(Aenderung);
  private readonly ueberschrift = viewChild<ElementRef<HTMLElement>>('ueberschrift');

  protected readonly geladen = lies('/api/einrichtung');
  /** Bleibt stehen, während das Backend neu startet. */
  private readonly stand = linkedSignal<Fortschritt | undefined, Fortschritt | undefined>({
    source: () => (this.geladen.hasValue() ? this.geladen.value() : undefined),
    computation: (neu, vorher) => neu ?? vorher?.value,
  });

  protected readonly namen = SCHRITTNAMEN;
  protected readonly schritte = computed(() => this.stand()?.schritte ?? []);
  protected readonly laeuft = computed(() => this.stand()?.laeuft ?? false);
  protected readonly offen = computed(() => this.schritte().filter(({ erledigt }) => !erledigt));

  /** Nach dem letzten Schritt kommt der Abschluss. */
  protected readonly gewaehlt = signal<Art | 'ABSCHLUSS' | undefined>(undefined);
  protected readonly stelle = computed(() =>
    this.schritte().findIndex(({ art }) => art === this.gewaehlt()),
  );
  protected readonly aktuell = computed(() => this.schritte()[this.stelle()]);

  protected readonly beschaeftigt = signal(false);
  protected readonly fehler = signal<Angabe | undefined>(undefined);

  constructor() {
    effect(() => {
      const stand = this.stand();
      if (stand && !untracked(this.gewaehlt)) {
        const naechster = stand.schritte.find(({ erledigt, bearbeitet }) =>
          stand.laeuft ? !bearbeitet : !erledigt,
        );
        this.zeige(naechster?.art ?? 'ABSCHLUSS');
      }
    });
    effect((aufraeumen) => {
      if (this.geladen.error()) {
        const warten = setTimeout(() => this.geladen.reload(), NACHSEHEN);
        aufraeumen(() => clearTimeout(warten));
      }
    });
  }

  protected lade() {
    this.geladen.reload();
  }

  protected zeige(schritt: Art | 'ABSCHLUSS') {
    this.fehler.set(undefined);
    this.gewaehlt.set(schritt);
    setTimeout(() => this.ueberschrift()?.nativeElement.focus());
  }

  protected zurueck() {
    const stelle = this.gewaehlt() === 'ABSCHLUSS' ? this.schritte().length : this.stelle();
    this.zeige(this.schritte()[stelle - 1].art);
  }

  protected bestaetige(art: Art) {
    return this.schliesseSchritt(() =>
      this.aenderung.sende('post', '/api/einrichtung/{art}/bestaetigung', { pfad: { art } }),
    );
  }

  protected ueberspringe(art: Art) {
    return this.schliesseSchritt(() =>
      this.aenderung.sende('post', '/api/einrichtung/{art}/ueberspringen', { pfad: { art } }),
    );
  }

  protected async benutze() {
    await this.versuche(async () => {
      if (this.laeuft()) {
        await this.aenderung.sende('post', '/api/einrichtung/abschluss', {});
      }
      this.anmeldung.verlasseEinrichtung();
    });
  }

  protected spaeter() {
    this.anmeldung.verlasseEinrichtung();
  }

  private schliesseSchritt(arbeit: () => Promise<void>) {
    return this.versuche(async () => {
      await arbeit();
      this.lade();
      this.zeige(this.schritte()[this.stelle() + 1]?.art ?? 'ABSCHLUSS');
    });
  }

  private async versuche(arbeit: () => Promise<void>) {
    if (this.beschaeftigt()) {
      return;
    }
    this.beschaeftigt.set(true);
    this.fehler.set(undefined);
    try {
      await arbeit();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      this.lade();
    } finally {
      this.beschaeftigt.set(false);
    }
  }
}
