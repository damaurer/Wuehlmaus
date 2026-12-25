import { HttpErrorResponse } from '@angular/common/http';
import { Component, ElementRef, inject, input, output, signal } from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { OffeneVorschlaege } from '../eingang/offene-vorschlaege';
import { type Angabe, Texte } from '../sprache/texte';
import { alternativerOrdner } from './einordnung';

type Alternative = components['schemas']['Alternative'];

const GEMEINSAM = 'gemeinsam';
let anzahl = 0;

/**
 * Legt Dokumente in einen anderen Ordner. Können sie danach mehr Personen sehen, fragt das Backend nach,
 * und erst der nächste Tipp auf den Knopf verschiebt sie.
 */
@Component({
  selector: 'app-ordnerwahl',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="verschiebe" (input)="nachgefragt.set(false)">
      @if (alternativen().length) {
        <div class="alternativen" role="group" [attr.aria-label]="t('vorschlag.auchMoeglich')">
          <p>{{ t('vorschlag.auchMoeglich') }}</p>
          @for (alternative of alternativen(); track $index) {
            <button type="button" app-knopf (click)="uebernimm(alternative, besitzer, kategorie)">
              <bdi>{{ alternativerOrdner(alternative, t) }}</bdi>
            </button>
          }
        </div>
      }
      <div class="feld">
        <label [for]="id + '-besitzer'">{{ t('dokument.besitzer') }}</label>
        <select #besitzer [id]="id + '-besitzer'" name="besitzer" [required]="ohneOrdner()">
          <option value="">
            {{ t(ohneOrdner() ? 'vorschlag.bitteWaehlen' : 'vorschlag.wieBisher') }}
          </option>
          <option [value]="gemeinsam">{{ t('einordnung.gemeinsam') }}</option>
          @for (person of personen.hasValue() ? personen.value() : []; track person.id) {
            <option [value]="person.id">{{ person.name }}</option>
          }
        </select>
      </div>
      <div class="feld">
        <label [for]="id + '-kategorie'">{{ t('dokument.kategorie') }}</label>
        <select #kategorie [id]="id + '-kategorie'" name="kategorie" [required]="ohneOrdner()">
          <option value="">
            {{ t(ohneOrdner() ? 'vorschlag.bitteWaehlen' : 'vorschlag.wieBisher') }}
          </option>
          @for (name of kategorien.hasValue() ? kategorien.value() : []; track name) {
            <option [value]="name">{{ name }}</option>
          }
        </select>
      </div>
      <app-eingabe
        [titel]="t('vorschlag.jahr')"
        feld="jahr"
        [pflicht]="false"
        [hoechstens]="4"
        [hilfe]="t('vorschlag.jahrHilfe')"
      />
      <button type="submit" app-knopf>
        {{ t(nachgefragt() ? 'vorschlag.trotzdemVerschieben' : 'vorschlag.verschieben') }}
      </button>
    </form>
  `,
  styleUrl: './ordnerwahl.css',
})
export class Ordnerwahl {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  private readonly offene = inject(OffeneVorschlaege);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  /** Welche es sind und wie die Person sie gerade eingeordnet sieht. */
  readonly dokumente = input.required<readonly components['schemas']['Auswahl'][]>();
  readonly alternativen = input<readonly Alternative[]>([]);
  /** Dann gibt es nichts, was bleiben könnte. */
  readonly ohneOrdner = input(false);
  readonly verschoben = output();
  /** Jemand war schneller. Was zu sehen ist, stimmt nicht mehr. */
  readonly veraltet = output<Angabe>();

  protected readonly alternativerOrdner = alternativerOrdner;
  protected readonly gemeinsam = GEMEINSAM;
  protected readonly id = `ordnerwahl-${++anzahl}`;
  protected readonly personen = lies('/api/personen/namen');
  protected readonly kategorien = lies('/api/kategorien');
  /** Die Person hat gelesen, wer die Dokumente danach sieht. */
  protected readonly nachgefragt = signal(false);

  /** Füllt das Formular aus und schickt es ab, damit auch hier erst die Nachfrage kommt. */
  protected uebernimm(
    { besitzerId, kategorie: name, jahr }: Alternative,
    besitzer: HTMLSelectElement,
    kategorie: HTMLSelectElement,
  ) {
    besitzer.value = besitzerId ?? GEMEINSAM;
    kategorie.value = name;
    this.element.querySelector<HTMLInputElement>('input[name=jahr]')!.value = String(jahr ?? '');
    this.nachgefragt.set(false);
    this.element.querySelector('form')?.requestSubmit();
  }

  protected readonly verschiebe = async ({ besitzer, kategorie, jahr }: Record<string, string>) => {
    try {
      await this.aenderung.sende('post', '/api/dokumente/verschiebung', {
        inhalt: {
          dokumente: [...this.dokumente()],
          besitzer: besitzer && besitzer !== GEMEINSAM ? besitzer : undefined,
          gemeinsam: besitzer === GEMEINSAM || undefined,
          kategorie: kategorie || undefined,
          // Aus „20a5“ wird 0, und das Backend sagt, welche Jahre gehen.
          jahr: jahr ? Number(jahr) || 0 : undefined,
          sichtBestaetigt: this.nachgefragt() || undefined,
        },
      });
    } catch (fehler) {
      const status = fehler instanceof HttpErrorResponse ? fehler.status : 0;
      if (status === 412) {
        this.veraltet.emit(fehlertext(fehler));
        return;
      }
      this.nachgefragt.set(status === 409);
      throw fehler;
    } finally {
      this.offene.ladeNeu();
    }
    this.verschoben.emit();
  };
}
