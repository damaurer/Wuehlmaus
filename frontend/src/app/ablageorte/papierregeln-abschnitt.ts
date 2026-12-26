import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import type { Ort } from './orte';

type Papierregel = components['schemas']['Papierregel'];

/** Welche Dokumente an einen Ort gehören. Gehören sie bisher woandershin, fragt das Backend erst nach. */
@Component({
  selector: 'app-papierregeln-abschnitt',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('papierregel.titel') }}</h2>
    <p class="neben">{{ t('papierregel.erklaerung', { ort: ort().name }) }}</p>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    <div role="alert">
      @if (fehler() ?? (regeln.error() ? fehlertext(regeln.error()) : undefined); as text) {
        <p>{{ t(text) }}</p>
      }
    </div>
    @if (hier().length) {
      <ul>
        @for (regel of hier(); track regel.id) {
          <li>
            <bdi>{{ beschreibe(regel) }}</bdi>
            <button
              type="button"
              app-knopf
              [attr.aria-label]="t('papierregel.entfernen', { regel: beschreibe(regel) })"
              (click)="entferne(regel)"
            >
              {{ t('ort.entfernen') }}
            </button>
          </li>
        }
      </ul>
    }
    <button
      type="button"
      app-knopf
      [attr.aria-label]="t('papierregel.neuFuer', { ort: ort().name })"
      [attr.aria-expanded]="offen()"
      (click)="schalte()"
    >
      {{ t('papierregel.neu') }}
    </button>
    @if (offen()) {
      <form [app-formular]="legeAn" (input)="nachgefragt.set(false)">
        <label class="feld">
          {{ t('dokument.kategorie') }}
          <select name="kategorie" required>
            <option value="">{{ t('vorschlag.bitteWaehlen') }}</option>
            @for (name of kategorien.hasValue() ? kategorien.value() : []; track name) {
              <option [value]="name">{{ name }}</option>
            }
          </select>
        </label>
        <label class="feld">
          {{ t('papierregel.besitz') }}
          <select name="besitz">
            <option value="ALLE">{{ t('papierregel.alle') }}</option>
            <option value="GEMEINSAM">{{ t('einordnung.gemeinsam') }}</option>
            @for (person of personen.hasValue() ? personen.value() : []; track person.id) {
              <option [value]="person.id">{{ person.name }}</option>
            }
          </select>
        </label>
        <app-eingabe
          [titel]="t('papierregel.jahr')"
          feld="jahr"
          [pflicht]="false"
          [hoechstens]="4"
        />
        <button type="submit" app-knopf>
          {{ t(nachgefragt() ? 'papierregel.trotzdem' : 'papierregel.speichern') }}
        </button>
      </form>
    }
  `,
  styleUrl: './ablageorte.css',
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 8px;
      padding-top: 10px;
      border-top: 1px solid var(--farbe-linie);
    }
    h2 {
      font-size: 1rem;
    }
    li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0 12px;
      padding: 4px 0;
      overflow-wrap: anywhere;
    }
    form {
      width: 100%;
    }
  `,
})
export class PapierregelnAbschnitt {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  protected readonly fehlertext = fehlertext;

  readonly ort = input.required<Ort>();

  protected readonly regeln = lies('/api/papierregeln');
  protected readonly hier = computed(() =>
    this.regeln.hasValue() ? this.regeln.value().filter((r) => r.ortId === this.ort().id) : [],
  );
  /** Lädt die Liste neu, ist `ort` ein anderes Objekt, aber derselbe Ort. Dann soll nichts zuklappen. */
  private readonly ortId = computed(() => this.ort().id);
  protected readonly offen = linkedSignal({ source: this.ortId, computation: () => false });
  /** Die Person hat gelesen, wohin es bisher gehört. */
  protected readonly nachgefragt = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly kategorien = lies('/api/kategorien', () => (this.offen() ? {} : undefined));
  protected readonly personen = lies('/api/personen/namen', () => (this.offen() ? {} : undefined));
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');

  /** „Steuern 2026, Erika“ */
  protected beschreibe({ kategorie, jahr, besitz, person }: Papierregel) {
    const wem = besitz === 'GEMEINSAM' ? this.t('einordnung.gemeinsam') : person;
    return [jahr ? `${kategorie} ${jahr}` : kategorie, ...(wem ? [wem] : [])].join(', ');
  }

  protected schalte() {
    this.vergiss();
    this.offen.update((offen) => !offen);
  }

  protected readonly legeAn = async ({ kategorie, besitz, jahr }: Record<string, string>) => {
    const person = besitz !== 'ALLE' && besitz !== 'GEMEINSAM' ? besitz : undefined;
    try {
      await this.aenderung.sende('post', '/api/papierregeln', {
        inhalt: {
          ort: this.ort().id,
          kategorie,
          besitz: person ? 'PERSON' : (besitz as 'ALLE' | 'GEMEINSAM'),
          person,
          // Aus „20a5“ wird 0, und das Backend sagt, welche Jahre gehen.
          jahr: jahr ? Number(jahr) || 0 : undefined,
          ersetzen: this.nachgefragt() || undefined,
        },
      });
    } catch (fehler) {
      this.nachgefragt.set(fehler instanceof HttpErrorResponse && fehler.status === 409);
      throw fehler;
    }
    this.fertig('papierregel.gespeichert');
  };

  protected async entferne({ id }: Papierregel) {
    this.vergiss();
    try {
      await this.aenderung.sende('post', '/api/papierregeln/{id}/entfernung', { pfad: { id } });
      this.fertig('papierregel.entfernt');
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      this.regeln.reload();
    }
  }

  private fertig(meldung: 'papierregel.gespeichert' | 'papierregel.entfernt') {
    this.vergiss();
    this.offen.set(false);
    this.meldung.set(angabe(meldung));
    this.regeln.reload();
    // Der angetippte Knopf verschwindet.
    this.ueberschrift().nativeElement.focus();
  }

  private vergiss() {
    this.nachgefragt.set(false);
    this.meldung.set(undefined);
    this.fehler.set(undefined);
  }
}
