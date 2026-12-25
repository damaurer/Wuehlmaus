import { Component, inject, output, signal } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { type Angabe, Texte } from '../sprache/texte';

type Bundesland = NonNullable<components['schemas']['Wohnort']['land']>;

const LAENDER: Record<Bundesland, Schluessel> = {
  BADEN_WUERTTEMBERG: 'bundesland.BADEN_WUERTTEMBERG',
  BAYERN: 'bundesland.BAYERN',
  BERLIN: 'bundesland.BERLIN',
  BRANDENBURG: 'bundesland.BRANDENBURG',
  BREMEN: 'bundesland.BREMEN',
  HAMBURG: 'bundesland.HAMBURG',
  HESSEN: 'bundesland.HESSEN',
  MECKLENBURG_VORPOMMERN: 'bundesland.MECKLENBURG_VORPOMMERN',
  NIEDERSACHSEN: 'bundesland.NIEDERSACHSEN',
  NORDRHEIN_WESTFALEN: 'bundesland.NORDRHEIN_WESTFALEN',
  RHEINLAND_PFALZ: 'bundesland.RHEINLAND_PFALZ',
  SAARLAND: 'bundesland.SAARLAND',
  SACHSEN: 'bundesland.SACHSEN',
  SACHSEN_ANHALT: 'bundesland.SACHSEN_ANHALT',
  SCHLESWIG_HOLSTEIN: 'bundesland.SCHLESWIG_HOLSTEIN',
  THUERINGEN: 'bundesland.THUERINGEN',
};

let anzahl = 0;

/** Das Bundesland des Haushalts, wegen der Feiertage. Jede Auswahl gilt sofort und für alle. */
@Component({
  selector: 'app-bundeslandwahl',
  template: `
    <label [for]="id">{{ t('bundesland.titel') }}</label>
    <select #feld [id]="id" [attr.aria-describedby]="id + '-hilfe'" (change)="waehle(feld)">
      <option value="" disabled [selected]="!land()">{{ t('bundesland.waehle') }}</option>
      @for (eintrag of laender; track eintrag[0]) {
        <option [value]="eintrag[0]" [selected]="eintrag[0] === land()">
          {{ t(eintrag[1]) }}
        </option>
      }
    </select>
    <p class="neben" [id]="id + '-hilfe'">{{ t('bundesland.hilfe') }}</p>
    <p role="status">{{ t(meldung()) }}</p>
    @if (fehler() ?? (gewaehlt.error() ? nichtGeladen : undefined); as fehler) {
      <p role="alert">{{ t(fehler) }}</p>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 6px;
      width: 100%;
      max-width: 26rem;
    }
    label {
      font-weight: 500;
    }
    select {
      width: 100%;
      min-height: var(--bedienhoehe);
      padding: 0 10px;
      color: inherit;
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
    }
    .neben {
      color: var(--farbe-nebentext);
      font-size: 0.9375rem;
    }
    p:empty {
      position: absolute;
    }
  `,
})
export class Bundeslandwahl {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly geaendert = output<void>();

  protected readonly id = `bundesland-${++anzahl}`;
  protected readonly laender = Object.entries(LAENDER) as [Bundesland, Schluessel][];
  protected readonly gewaehlt = lies('/api/bundesland');
  protected readonly nichtGeladen: Schluessel = 'bundesland.nichtGeladen';
  protected readonly meldung = signal<Schluessel | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);

  protected land() {
    return this.gewaehlt.hasValue() ? this.gewaehlt.value().land : undefined;
  }

  protected async waehle(feld: HTMLSelectElement) {
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    const land = feld.value as Bundesland;
    try {
      await this.aenderung.sende('put', '/api/bundesland', { inhalt: { land } });
      this.gewaehlt.set({ land });
      this.meldung.set('allgemein.gespeichert');
      this.geaendert.emit();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      feld.value = this.land() ?? '';
    }
  }
}
