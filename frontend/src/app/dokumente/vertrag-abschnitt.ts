import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Zuordnung = components['schemas']['Zugehoerigkeit']['zuordnung'];

const WAHL: [Zuordnung, Schluessel][] = [
  ['AUTOMATISCH', 'vertrag.zuordnung.AUTOMATISCH'],
  ['EIGENER', 'vertrag.zuordnung.EIGENER'],
  ['KEINER', 'vertrag.zuordnung.KEINER'],
];

/** Zu welchem Vertrag das Dokument gehört. Das lässt sich hier auch ändern. */
@Component({
  selector: 'app-vertrag-abschnitt',
  imports: [Formular, Knopf, RouterLink],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('vertrag.vertrag') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    @if (stand.hasValue()) {
      @if (stand.value().vertrag; as vertrag) {
        @let satz = teile('vertrag.zuordnung.zu', 'name');
        <p>
          {{ satz.davor
          }}<a [routerLink]="['/ueberblick/vertraege', vertrag.dokument.nummer]"
            ><bdi>{{ vertrag.name }}</bdi></a
          >{{ satz.danach }}
        </p>
      } @else {
        <p>{{ t('vertrag.zuordnung.keiner') }}</p>
      }
      <div class="knoepfe">
        <button
          type="button"
          app-knopf
          [attr.aria-expanded]="offen()"
          (click)="offen.set(!offen())"
        >
          {{ t('vertrag.zuordnung.aendern') }}
        </button>
      </div>
      @if (offen()) {
        <form [app-formular]="speichere">
          <div class="feld">
            <label for="vertrag-zuordnung">{{ t('vertrag.zuordnung.frage') }}</label>
            <select id="vertrag-zuordnung" name="wahl">
              @for (eine of wahl; track eine[0]) {
                <option [value]="eine[0]" [selected]="eine[0] === stand.value().zuordnung">
                  {{ t(eine[1]) }}
                </option>
              }
              @for (vertrag of andere(); track vertrag.dokument.nummer) {
                <option
                  [value]="vertrag.dokument.nummer"
                  [selected]="
                    stand.value().zuordnung === 'MIT' &&
                    vertrag.dokument.nummer === stand.value().vertrag?.dokument?.nummer
                  "
                >
                  {{ vertrag.name }}
                </option>
              }
            </select>
          </div>
          <button type="submit" app-knopf>{{ t('allgemein.speichern') }}</button>
        </form>
      }
    }
  `,
  styleUrls: ['./ordnerwahl.css', './einordnung-abschnitt.css'],
  styles: `
    p {
      font-weight: inherit;
    }
    .neben:empty {
      display: none;
    }
    form {
      margin-top: 10px;
    }
  `,
})
export class VertragAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly teile = this.texte.teile;
  private readonly aenderung = inject(Aenderung);
  protected readonly wahl = WAHL;

  readonly nummer = input.required<number>();
  /** Im Verlauf steht etwas Neues. */
  readonly veraltet = output();

  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');
  protected readonly offen = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });

  protected readonly stand = lies('/api/dokumente/{nummer}/vertrag', () => ({
    pfad: { nummer: this.nummer() },
  }));
  /** Erst, wenn sie jemand braucht. */
  private readonly vertraege = lies('/api/vertraege', () =>
    this.offen() ? { suche: { alle: true } } : undefined,
  );
  protected readonly andere = computed(() =>
    this.vertraege.hasValue()
      ? [...this.vertraege.value().laufend, ...this.vertraege.value().beendet].filter(
          ({ dokument }) => dokument.nummer !== this.nummer(),
        )
      : [],
  );

  protected readonly speichere = async ({ wahl }: Record<string, string>) => {
    const vertrag = Number(wahl) || undefined;
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/vertrag', {
      pfad: { nummer: this.nummer() },
      inhalt: { zuordnung: vertrag ? 'MIT' : (wahl as Zuordnung), vertrag },
    });
    this.offen.set(false);
    this.meldung.set(angabe('allgemein.gespeichert'));
    this.ueberschrift().nativeElement.focus();
    this.stand.reload();
    this.veraltet.emit();
  };
}
