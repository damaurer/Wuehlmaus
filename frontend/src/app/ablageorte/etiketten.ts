import { Component, DOCUMENT, computed, inject, linkedSignal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';
import { ARTEN, type Ort, zurAuswahl } from './orte';

/** So viele nimmt die API an. */
const HOECHSTENS = 320;

/** Ablageorte wählen und ihre Etiketten als PDF holen. `ort` in der Adresse wählt einen schon aus. */
@Component({
  selector: 'app-etiketten',
  imports: [Knopf, Seite],
  template: `
    <app-seite [titel]="t('etikett.titel')">
      <p>{{ t('etikett.erklaerung') }}</p>
      @if (nurHier) {
        <p class="hinweis">{{ t('etikett.nurHier') }}</p>
      }
      <p class="neben">
        @let text = teile('etikett.adresse', 'adresse');
        {{ text.davor
        }}<strong
          ><bdi>{{ adresse }}</bdi></strong
        >{{ text.danach }}
      </p>
      <p class="neben">{{ t('etikett.adresseBleibt') }}</p>
      @if (orte.error(); as grund) {
        <p role="alert">{{ t(fehlertext(grund)) }}</p>
      }
      @if (orte.hasValue() && !zeilen().length) {
        <p>{{ t('ort.keine') }}</p>
      }
      @if (zeilen().length) {
        <div class="aktionen">
          @if (gewaehlt().size > hoechstens) {
            <p role="alert" class="hinweis">{{ t('etikett.zuViele', { hoechstens }) }}</p>
          } @else if (gewaehlt().size) {
            <a app-knopf art="haupt" download [href]="pdf()">{{
              t('etikett.herunterladen', { anzahl: gewaehlt().size })
            }}</a>
          }
          @if (ordnerUndKisten().length) {
            <button type="button" app-knopf (click)="waehleOrdnerUndKisten()">
              {{ t('etikett.ordnerUndKisten') }}
            </button>
          }
          @if (gewaehlt().size) {
            <button type="button" app-knopf (click)="waehleKeine()">
              {{ t('etikett.keineWaehlen') }}
            </button>
          }
        </div>
        <ul>
          @for (ort of zeilen(); track ort.id) {
            <li>
              <label>
                <input
                  #feld
                  type="checkbox"
                  [checked]="gewaehlt().has(ort.nummer)"
                  (change)="kreuzeAn(ort.nummer, feld.checked)"
                />
                <span>
                  <bdi>{{ ort.text }}</bdi>
                  <span class="neben">{{ t(arten[ort.art]) }}</span>
                </span>
              </label>
            </li>
          }
        </ul>
      }
    </app-seite>
  `,
  styleUrl: './ablageorte.css',
  styles: `
    .aktionen {
      position: sticky;
      z-index: 1;
      top: 0;
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      width: 100%;
      padding: 8px 0;
      background: var(--farbe-grund);
    }
    li {
      border-top: 1px solid var(--farbe-linie);
    }
    label {
      display: flex;
      align-items: center;
      gap: 12px;
      min-height: var(--bedienhoehe);
      padding: 8px 0;
      overflow-wrap: anywhere;
      cursor: pointer;
    }
    label > span {
      display: flex;
      flex-wrap: wrap;
      gap: 0 10px;
      min-width: 0;
    }
    input {
      flex: none;
      width: 22px;
      height: 22px;
      margin: 0;
      accent-color: var(--farbe-haupt);
    }
  `,
})
export class Etiketten {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly teile = this.texte.teile;
  protected readonly fehlertext = fehlertext;
  protected readonly arten = ARTEN;
  protected readonly hoechstens = HOECHSTENS;

  private readonly ort = inject(DOCUMENT).location;
  /** Dieselbe schreibt das Backend in den Code. */
  protected readonly adresse = this.ort.origin;
  protected readonly nurHier = /^(localhost|127\..*|\[::1\])$/.test(this.ort.hostname);

  private readonly vorgewaehlt = Number(
    inject(ActivatedRoute).snapshot.queryParamMap.get('ort') ?? NaN,
  );
  protected readonly orte = lies('/api/orte');
  protected readonly zeilen = computed(() =>
    zurAuswahl(this.orte.hasValue() ? this.orte.value() : []),
  );
  protected readonly ordnerUndKisten = computed(() =>
    this.zeilen().filter(({ art }) =>
      (['ORDNER', 'KISTE'] satisfies Ort['art'][] as string[]).includes(art),
    ),
  );
  protected readonly gewaehlt = linkedSignal<ReturnType<typeof zurAuswahl>, ReadonlySet<number>>({
    source: this.zeilen,
    computation: (zeilen, vorher) => {
      const bisher = vorher?.source.length ? vorher.value : new Set([this.vorgewaehlt]);
      return new Set(zeilen.map(({ nummer }) => nummer).filter((nummer) => bisher.has(nummer)));
    },
  });
  /** In der Reihenfolge der Liste, so liegen Etiketten eines Schranks beieinander. */
  protected readonly pdf = computed(() => {
    const nummern = this.zeilen()
      .map(({ nummer }) => nummer)
      .filter((nummer) => this.gewaehlt().has(nummer));
    return `/api/orte/etiketten?ort=${nummern.join(',')}&ngsw-bypass`;
  });

  protected kreuzeAn(nummer: number, an: boolean) {
    this.gewaehlt.update((vorher) => {
      const danach = new Set(vorher);
      if (an) {
        danach.add(nummer);
      } else {
        danach.delete(nummer);
      }
      return danach;
    });
  }

  protected waehleOrdnerUndKisten() {
    this.gewaehlt.set(new Set(this.ordnerUndKisten().map(({ nummer }) => nummer)));
  }

  protected waehleKeine() {
    this.gewaehlt.set(new Set());
  }
}
