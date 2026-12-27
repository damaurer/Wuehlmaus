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
import { Aenderung, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Kaufformular } from '../ueberblick/kaufformular';
import { Kaufkarte } from '../ueberblick/kaufkarte';

type Kaufverweis = components['schemas']['Kaufverweis'];

/** Der Kauf, den ein Beleg nennt, oder der, zu dem eine Anleitung oder Garantiekarte gehört. */
@Component({
  selector: 'app-kauf-abschnitt',
  imports: [Formular, Kaufformular, Kaufkarte, Knopf, RouterLink],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('kauf.abschnitt') }}</h2>
    <p role="status" class="neben">{{ t(meldung()) }}</p>
    @if (stand.hasValue()) {
      @let wert = stand.value();
      @if (wert.kauf; as kauf) {
        <app-kaufkarte [kauf]="kauf" [mitBeleg]="false" (geaendert)="melde($event)" />
      } @else {
        @for (eintrag of wert.gehoertZu; track eintrag.nummer) {
          @let satz = verweis(eintrag);
          <p>
            {{ satz.davor
            }}<a [routerLink]="['/dokumente', eintrag.nummer]"
              ><bdi>{{ eintrag.name }}</bdi></a
            >{{ satz.danach }}
          </p>
        } @empty {
          <p>{{ t(wert.ausgeschlossen ? 'kauf.ausgeschlossen' : 'kauf.keiner') }}</p>
        }
        <div class="knoepfe">
          @if (!wert.gehoertZu.length) {
            <button
              type="button"
              app-knopf
              [attr.aria-expanded]="offen() === 'AUFNEHMEN'"
              (click)="oeffne('AUFNEHMEN')"
            >
              {{ t('kauf.aufnehmen') }}
            </button>
          }
          <button
            type="button"
            app-knopf
            [attr.aria-expanded]="offen() === 'ZUORDNEN'"
            (click)="oeffne('ZUORDNEN')"
          >
            {{ t('kauf.zuordnen') }}
          </button>
        </div>
        @if (offen() === 'AUFNEHMEN') {
          <app-kaufformular [nummer]="nummer()" (gespeichert)="melde(gespeichert)" />
        } @else if (offen() === 'ZUORDNEN' && kaeufe.hasValue()) {
          @if (kaeufe.value().length) {
            <form [app-formular]="ordneZu">
              <div class="feld">
                <label for="kauf-zuordnung">{{ t('kauf.zuordnen.frage') }}</label>
                <select id="kauf-zuordnung" name="kauf">
                  @for (kauf of kaeufe.value(); track kauf.beleg.nummer) {
                    <option
                      [value]="kauf.beleg.nummer"
                      [selected]="kauf.beleg.nummer === wert.gehoertZu[0]?.nummer"
                    >
                      {{ kauf.name }}
                    </option>
                  }
                </select>
              </div>
              <button type="submit" app-knopf>{{ t('allgemein.speichern') }}</button>
            </form>
          } @else {
            <p>{{ t('kauf.zuordnen.keine') }}</p>
          }
        }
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
    form,
    app-kaufformular {
      margin-top: 10px;
    }
  `,
})
export class KaufAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  protected readonly gespeichert = angabe('allgemein.gespeichert');

  readonly nummer = input.required<number>();
  /** Im Verlauf steht etwas Neues. */
  readonly veraltet = output();

  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');
  protected readonly offen = linkedSignal<number, 'AUFNEHMEN' | 'ZUORDNEN' | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });

  protected readonly stand = lies('/api/dokumente/{nummer}/kauf', () => ({
    pfad: { nummer: this.nummer() },
  }));
  private readonly zuordnen = computed(() => this.offen() === 'ZUORDNEN');
  /** Erst, wenn sie jemand braucht. */
  protected readonly kaeufe = lies('/api/kaeufe', () =>
    this.zuordnen() ? { suche: { alle: true } } : undefined,
  );

  protected verweis({ sicher }: Kaufverweis) {
    return this.texte.teile(sicher ? 'kauf.gehoertZu' : 'kauf.vielleichtZu', 'name');
  }

  protected oeffne(was: 'AUFNEHMEN' | 'ZUORDNEN') {
    this.offen.set(this.offen() === was ? undefined : was);
  }

  protected readonly ordneZu = async ({ kauf }: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/kauf/unterlagen/{unterlage}', {
      pfad: { nummer: Number(kauf), unterlage: this.nummer() },
      inhalt: { passt: true },
    });
    this.melde(this.gespeichert);
  };

  protected melde(meldung: Angabe) {
    this.offen.set(undefined);
    this.meldung.set(meldung);
    this.ueberschrift().nativeElement.focus();
    this.stand.reload();
    this.veraltet.emit();
  }
}
