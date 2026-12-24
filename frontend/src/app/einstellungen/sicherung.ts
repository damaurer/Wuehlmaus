import { Component, computed, effect, inject, output, signal } from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

const NACHSEHEN = 5_000;

/** Wohin die Wühlmaus sichert und ob das klappt, nur für den Verwalter. */
@Component({
  selector: 'app-sicherung',
  imports: [Knopf],
  templateUrl: './sicherung.html',
  styleUrls: ['./abschnitt.css', './sicherung.css'],
})
export class Sicherung {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  protected readonly zurueckspielen = 'docker compose run --rm backend sicherung-zurueckspielen';
  protected readonly geladen = lies('/api/sicherung');

  /** Das Ziel ist jetzt eingerichtet. */
  readonly geaendert = output();

  protected readonly beschaeftigt = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  protected readonly letzte = computed(() => {
    const stand = this.geladen.hasValue() ? this.geladen.value() : undefined;
    return stand?.letzte
      ? this.t('sicherung.letzte', {
          zeitpunkt: this.texte.zeitpunkt(stand.letzte),
          anzahl: stand.dateien,
        })
      : this.t('sicherung.nochKeine');
  });

  /** Das Ziel war eingerichtet oder eingestellt und lässt sich so nicht nutzen. */
  protected readonly gestoert = computed(() => {
    const zustand = this.geladen.hasValue() ? this.geladen.value().zustand : 'KEINES';
    return !['BEREIT', 'KEINES', 'NEU'].includes(zustand);
  });

  constructor() {
    // Solange gesichert wird oder am Gerät noch etwas einzustellen ist, ändert sich der Stand von selbst.
    effect((aufraeumen) => {
      if (this.geladen.isLoading()) {
        return;
      }
      const stand = this.geladen.hasValue() ? this.geladen.value() : undefined;
      if (stand && !stand.laeuft && (stand.zustand === 'BEREIT' || stand.einrichtbar)) {
        return;
      }
      const warten = setTimeout(() => this.geladen.reload(), NACHSEHEN);
      aufraeumen(() => clearTimeout(warten));
    });
  }

  protected async richteEin() {
    await this.versuche(() => this.aenderung.sende('put', '/api/sicherung/ziel', {}));
    this.geaendert.emit();
  }

  protected async sichere() {
    await this.versuche(() => this.aenderung.sende('post', '/api/sicherung', {}));
  }

  private async versuche(arbeit: () => Promise<unknown>) {
    this.beschaeftigt.set(true);
    try {
      await arbeit();
      this.meldung.set(angabe('sicherung.begonnen'));
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.beschaeftigt.set(false);
      this.geladen.reload();
    }
  }
}
