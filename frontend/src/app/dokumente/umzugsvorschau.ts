import { Component, computed, inject, output, signal } from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte } from '../sprache/texte';
import { Umzugsdateien } from './umzugsdateien';

type Ordnergruppe = components['schemas']['Ordnergruppe'];

const JE_TEIL = 50;

/** Welche Datei wohin käme, nach Ordnern zusammengefasst. Ordner und Dateien lassen sich ausnehmen. */
@Component({
  selector: 'app-umzugsvorschau',
  imports: [Knopf, Umzugsdateien],
  template: `
    <fieldset>
      <legend>{{ t('umsortierung.zusammenfassen') }}</legend>
      <label>
        <input
          type="radio"
          name="umzug-nach"
          [checked]="nach() === 'NEU'"
          (change)="fasseZusammen('NEU')"
        />
        {{ t('umsortierung.nachNeu') }}
      </label>
      <label>
        <input
          type="radio"
          name="umzug-nach"
          [checked]="nach() === 'ALT'"
          (change)="fasseZusammen('ALT')"
        />
        {{ t('umsortierung.nachAlt') }}
      </label>
    </fieldset>
    @if (meldung() ?? fehler(); as text) {
      <p role="alert">{{ t(text) }}</p>
    }
    <ul>
      @for (gruppe of gruppen(); track gruppe.ordner) {
        @let name = gruppe.ordner || t('umsortierung.oberster');
        <li>
          <h3>
            <bdi>{{ name }}</bdi>
          </h3>
          <p class="neben">
            {{
              gruppe.ausgenommen
                ? t('umsortierung.davonAusgenommen', {
                    anzahl: gruppe.dateien,
                    ausgenommen: gruppe.ausgenommen,
                  })
                : t('umsortierung.dateien', { anzahl: gruppe.dateien })
            }}
          </p>
          <div class="zeile">
            <label>
              <input
                type="checkbox"
                [checked]="gruppe.ausgenommen < gruppe.dateien"
                [indeterminate]="gruppe.ausgenommen > 0 && gruppe.ausgenommen < gruppe.dateien"
                [disabled]="inArbeit()"
                [attr.aria-label]="t('umsortierung.ordnerUmziehenName', { ordner: name })"
                (change)="waehle(gruppe)"
              />
              {{ t('umsortierung.ordnerUmziehen') }}
            </label>
            <button
              type="button"
              app-knopf
              [attr.aria-label]="t('umsortierung.zeigenName', { ordner: name })"
              [attr.aria-expanded]="offen() === gruppe.ordner"
              (click)="oeffne(gruppe)"
            >
              {{ t('umsortierung.zeigen') }}
            </button>
          </div>
          @if (offen() === gruppe.ordner) {
            <app-umzugsdateien
              [ordner]="gruppe.ordner"
              [nach]="nach()"
              [stand]="stand()"
              (gewaehlt)="ladeNeu()"
            />
          }
        </li>
      }
    </ul>
    @if (teile() > 1) {
      <nav [attr.aria-label]="t('allgemein.teileDerListe')">
        @if (teil() > 1) {
          <button type="button" app-knopf (click)="blaettere(-1)">
            {{ t('umsortierung.vorige') }}
          </button>
        }
        <span role="status">{{ t('allgemein.teilVon', { teil: teil(), teile: teile() }) }}</span>
        @if (teil() < teile()) {
          <button type="button" app-knopf (click)="blaettere(1)">
            {{ t('umsortierung.naechste') }}
          </button>
        }
      </nav>
    }
  `,
  styleUrl: './umzugsvorschau.css',
})
export class Umzugsvorschau {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  /** Es soll jetzt etwas anderes umziehen als vorher. */
  readonly gewaehlt = output();

  protected readonly nach = signal<'NEU' | 'ALT'>('NEU');
  protected readonly teil = signal(1);
  /** Der Ordner, dessen Dateien zu sehen sind. Leer ist der oberste im Bestand. */
  protected readonly offen = signal<string | undefined>(undefined);
  /** Zählt, wie oft ein ganzer Ordner gewählt wurde. Dann ändern sich auch die Dateien darin. */
  protected readonly stand = signal(0);
  protected readonly inArbeit = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  private readonly ordner = lies('/api/umsortierung/ordner', () => ({
    suche: { nach: this.nach(), seite: this.teil() - 1 },
  }));
  protected readonly gruppen = computed(() =>
    this.ordner.hasValue() ? this.ordner.value().ordner : [],
  );
  protected readonly teile = computed(() =>
    this.ordner.hasValue() ? Math.ceil(this.ordner.value().gesamt / JE_TEIL) : 1,
  );
  protected readonly fehler = computed(() => {
    const fehler = this.ordner.error();
    return fehler ? fehlertext(fehler) : undefined;
  });

  protected fasseZusammen(nach: 'NEU' | 'ALT') {
    this.offen.set(undefined);
    this.teil.set(1);
    this.nach.set(nach);
  }

  protected oeffne({ ordner }: Ordnergruppe) {
    this.offen.update((bisher) => (bisher === ordner ? undefined : ordner));
  }

  protected blaettere(schritt: number) {
    this.offen.set(undefined);
    this.teil.update((teil) => teil + schritt);
  }

  /** Ist erst ein Teil ausgenommen, kommt der ganze Ordner wieder mit. */
  protected async waehle({ ordner, ausgenommen }: Ordnergruppe) {
    this.inArbeit.set(true);
    this.meldung.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/umsortierung/auswahl', {
        inhalt: { ordner, nach: this.nach(), ausgenommen: ausgenommen === 0 },
      });
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.inArbeit.set(false);
      this.stand.update((stand) => stand + 1);
      this.ladeNeu();
    }
  }

  protected ladeNeu() {
    this.ordner.reload();
    this.gewaehlt.emit();
  }
}
