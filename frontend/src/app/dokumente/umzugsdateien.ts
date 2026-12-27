import { Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte } from '../sprache/texte';

type Umzugsdatei = components['schemas']['Umzugsdatei'];

const JE_TEIL = 50;

const GRUENDE: Record<NonNullable<Umzugsdatei['grund']>, Schluessel> = {
  GEAENDERT: 'umsortierung.warum.geaendert',
  ANDERER_ORDNER: 'umsortierung.warum.andererOrdner',
  FEHLT: 'umsortierung.warum.fehlt',
  KEINE_RECHTE: 'umsortierung.warum.keineRechte',
  BELEGT: 'umsortierung.warum.belegt',
  BESCHRAENKT: 'umsortierung.warum.beschraenkt',
  FEHLER: 'umsortierung.warum.fehler',
};

/** Woher und wohin jede Datei zieht: ein Ordner der Vorschau oder was in einem Durchgang geblieben ist. */
@Component({
  selector: 'app-umzugsdateien',
  imports: [Knopf, RouterLink],
  template: `
    @if (meldung() ?? fehler(); as text) {
      <p role="alert">{{ t(text) }}</p>
    }
    <ul>
      @for (datei of dateien(); track datei.id) {
        <li>
          <div class="kopf">
            <a [routerLink]="['/dokumente', datei.nummer]"
              ><bdi>{{ datei.titel }}</bdi></a
            >
            @if (ordner() !== undefined) {
              <label>
                <input
                  type="checkbox"
                  [checked]="!datei.ausgenommen"
                  [disabled]="inArbeit()"
                  [attr.aria-label]="t('umsortierung.dateiUmziehenName', { titel: datei.titel })"
                  (change)="waehle(datei)"
                />
                {{ t('umsortierung.dateiUmziehen') }}
              </label>
            }
          </div>
          <dl [class.ausgenommen]="datei.ausgenommen">
            <div>
              <dt>{{ t('umsortierung.bisher') }}</dt>
              <dd>
                <bdi>{{ datei.von }}</bdi>
              </dd>
            </div>
            <div>
              <dt>{{ t('umsortierung.neu') }}</dt>
              <dd>
                <bdi>{{ datei.nach }}</bdi>
              </dd>
            </div>
          </dl>
          @if (datei.grund; as grund) {
            <p class="grund">{{ t(gruende[grund]) }}</p>
          }
        </li>
      }
    </ul>
    @if (teile() > 1) {
      <nav [attr.aria-label]="t('allgemein.teileDerListe')">
        @if (teil() > 1) {
          <button type="button" app-knopf (click)="teil.set(teil() - 1)">
            {{ t('umsortierung.vorige') }}
          </button>
        }
        <span role="status">{{ t('allgemein.teilVon', { teil: teil(), teile: teile() }) }}</span>
        @if (teil() < teile()) {
          <button type="button" app-knopf (click)="teil.set(teil() + 1)">
            {{ t('umsortierung.naechste') }}
          </button>
        }
      </nav>
    }
  `,
  styleUrl: './umzugsdateien.css',
})
export class Umzugsdateien {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  /** Für die Vorschau: welcher Ordner, und ob der neue oder der bisherige gemeint ist. */
  readonly ordner = input<string>();
  readonly nach = input<'NEU' | 'ALT'>('NEU');
  /** Für das, was geblieben ist. */
  readonly durchgang = input<string>();
  /** Ändert sich, wenn neu zu laden ist. */
  readonly stand = input<unknown>();
  readonly gewaehlt = output();

  protected readonly gruende = GRUENDE;
  protected readonly teil = signal(1);
  protected readonly inArbeit = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  private readonly vorschau = lies('/api/umsortierung/dateien', () => {
    const ordner = this.ordner();
    return ordner === undefined
      ? undefined
      : { suche: { nach: this.nach(), ordner, seite: this.teil() - 1 } };
  });
  private readonly gebliebene = lies('/api/umsortierung/{durchgang}/gebliebene', () => {
    const durchgang = this.durchgang();
    return durchgang ? { pfad: { durchgang }, suche: { seite: this.teil() - 1 } } : undefined;
  });
  private readonly quelle = computed(() => (this.durchgang() ? this.gebliebene : this.vorschau));
  protected readonly dateien = computed(() => {
    const quelle = this.quelle();
    return quelle.hasValue() ? quelle.value().dateien : [];
  });
  protected readonly teile = computed(() => {
    const quelle = this.quelle();
    return quelle.hasValue() ? Math.ceil(quelle.value().gesamt / JE_TEIL) : 1;
  });
  protected readonly fehler = computed(() => {
    const fehler = this.quelle().error();
    return fehler ? fehlertext(fehler) : undefined;
  });

  constructor() {
    let vorher: unknown;
    effect(() => {
      const jetzt = this.stand();
      if (vorher !== undefined && jetzt !== vorher) {
        this.vorschau.reload();
      }
      vorher = jetzt;
    });
  }

  protected async waehle({ id, ausgenommen }: Umzugsdatei) {
    this.inArbeit.set(true);
    this.meldung.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/umsortierung/auswahl', {
        inhalt: { datei: id, nach: this.nach(), ausgenommen: !ausgenommen },
      });
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.inArbeit.set(false);
      this.vorschau.reload();
      this.gewaehlt.emit();
    }
  }
}
