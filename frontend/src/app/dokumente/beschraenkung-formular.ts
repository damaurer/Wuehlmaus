import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  computed,
  effect,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  untracked,
} from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte } from '../sprache/texte';

type Sichtregel = components['schemas']['Sichtregel'];
type Gruppe = components['schemas']['Gruppe'];

/** Ein Dokument nach seiner Nummer oder ein Ordner nach seiner Id. */
export type Sichtziel = { readonly nummer: number } | { readonly ordner: string };

let anzahl = 0;

/**
 * Stellt ein, wer ein Dokument oder einen Ordner sieht. Bei jeder Änderung steht da, was sie bewirken würde. Sehen
 * es danach mehr Personen, fragt das Backend nach, und erst der nächste Tipp auf den Knopf speichert.
 */
@Component({
  selector: 'app-beschraenkung-formular',
  imports: [Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <fieldset>
        <legend>{{ t('beschraenkung.werDarf') }}</legend>
        <label
          ><input
            type="radio"
            [name]="id"
            [checked]="!beschraenkt()"
            (change)="waehle({ beschraenkt: false })"
          />
          {{ t('beschraenkung.nichtBeschraenken') }}</label
        >
        <label
          ><input
            type="radio"
            [name]="id"
            [checked]="beschraenkt()"
            (change)="waehle({ beschraenkt: true })"
          />
          {{ t('beschraenkung.nurBestimmte') }}</label
        >
      </fieldset>
      @if (beschraenkt()) {
        <fieldset>
          <legend>{{ t('beschraenkung.personen') }}</legend>
          @for (person of personen.hasValue() ? personen.value() : []; track person.id) {
            <label
              ><input
                type="checkbox"
                [checked]="entwurf().personen.includes(person.id)"
                (change)="waehle({ personen: umgeschaltet(entwurf().personen, person.id) })"
              />
              <bdi>{{ person.name }}</bdi></label
            >
          }
        </fieldset>
        @if (gruppen.hasValue() && gruppen.value().length) {
          <fieldset>
            <legend>{{ t('beschraenkung.gruppen') }}</legend>
            @for (gruppe of gruppen.value(); track gruppe.id) {
              <label
                ><input
                  type="checkbox"
                  [checked]="entwurf().gruppen.includes(gruppe.id)"
                  (change)="waehle({ gruppen: umgeschaltet(entwurf().gruppen, gruppe.id) })"
                />
                <span>{{ mitMitgliedern(gruppe) }}</span></label
              >
            }
          </fieldset>
        }
      }
      <div class="vorschau" role="status">
        @if (hinderung(); as grund) {
          <p class="hinweis">{{ t(grund) }}</p>
        } @else if (vorschau(); as danach) {
          <p class="titel">{{ t('beschraenkung.vorschau') }}</p>
          <p>
            {{
              danach.alle
                ? t('beschraenkung.danachAlle', { ordner: istOrdner() ? 'ja' : 'nein' })
                : t('beschraenkung.danachNur', { namen: aufzaehlung(danach.sehen) })
            }}
          </p>
          @if (danach.neu.length) {
            <p class="hinweis">
              {{ t('beschraenkung.kommtDazu', { namen: aufzaehlung(danach.neu) }) }}
            </p>
          }
          @if (danach.nichtMehr.length) {
            <p>{{ t('beschraenkung.faelltWeg', { namen: aufzaehlung(danach.nichtMehr) }) }}</p>
          }
          @if (istOrdner()) {
            <p class="neben">{{ t('beschraenkung.betrifft', { anzahl: danach.dokumente }) }}</p>
          }
          @if (danach.hinweis; as hinweis) {
            <p class="neben">{{ t(hinweis) }}</p>
          }
        }
      </div>
      <button type="submit" app-knopf>
        {{ t(nachgefragt() ? 'beschraenkung.trotzdem' : 'beschraenkung.speichern') }}
      </button>
    </form>
  `,
  styleUrl: './beschraenkung-formular.css',
})
export class BeschraenkungFormular {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly aufzaehlung = this.texte.aufzaehlung;
  private readonly aenderung = inject(Aenderung);
  private readonly ich = inject(Anmeldung).person;

  readonly ziel = input.required<Sichtziel>();
  /** Wie es gerade eingestellt ist. */
  readonly regel = input.required<Sichtregel>();
  readonly gespeichert = output();
  /** Jemand war schneller. Was zu sehen ist, stimmt nicht mehr. */
  readonly veraltet = output<Angabe>();

  protected readonly id = `beschraenkung-${++anzahl}`;
  protected readonly personen = lies('/api/personen/namen');
  protected readonly gruppen = lies('/api/gruppen/namen');

  protected readonly entwurf = linkedSignal<Sichtregel>(() => this.regel());
  protected readonly beschraenkt = computed(() => this.entwurf().beschraenkt);
  protected readonly istOrdner = computed(() => 'ordner' in this.ziel());
  /** Die Person hat gelesen, wer es danach zusätzlich sieht. */
  protected readonly nachgefragt = signal(false);
  protected readonly vorschau = signal<components['schemas']['Sichtvorschau'] | undefined>(
    undefined,
  );
  /** Warum es so nicht geht. */
  protected readonly hinderung = signal<Angabe | undefined>(undefined);
  private abfrage = 0;

  constructor() {
    // Ein anderes Ziel oder ein neuer Stand: Was für den vorigen galt, zählt nicht mehr.
    effect(() => {
      this.ziel();
      this.regel();
      untracked(() => this.vergiss());
    });
  }

  protected umgeschaltet(ids: readonly string[], id: string) {
    return ids.includes(id) ? ids.filter((eine) => eine !== id) : [...ids, id];
  }

  protected mitMitgliedern({ name, mitglieder }: Gruppe) {
    return mitglieder.length
      ? this.t('beschraenkung.gruppeMit', {
          name,
          mitglieder: this.aufzaehlung(mitglieder.map((eines) => eines.name)),
        })
      : this.t('beschraenkung.gruppeLeer', { name });
  }

  protected waehle(wahl: Partial<Sichtregel>) {
    this.entwurf.update((bisher) => ({ ...bisher, ...wahl }));
    const { beschraenkt, personen, gruppen } = this.entwurf();
    const ich = this.ich()?.id;
    if (wahl.beschraenkt && beschraenkt && ich && !personen.length && !gruppen.length) {
      this.entwurf.update((bisher) => ({ ...bisher, personen: [ich] }));
    }
    void this.zeigeVorschau();
  }

  private vergiss() {
    this.abfrage++;
    this.nachgefragt.set(false);
    this.vorschau.set(undefined);
    this.hinderung.set(undefined);
  }

  private async zeigeVorschau() {
    this.nachgefragt.set(false);
    const abfrage = ++this.abfrage;
    const ziel = this.ziel();
    const inhalt = this.wunsch();
    try {
      const vorschau = await ('ordner' in ziel
        ? this.aenderung.sende('post', '/api/ordner/{id}/beschraenkung/vorschau', {
            pfad: { id: ziel.ordner },
            inhalt,
          })
        : this.aenderung.sende('post', '/api/dokumente/{nummer}/beschraenkung/vorschau', {
            pfad: { nummer: ziel.nummer },
            inhalt,
          }));
      // Wer schnell mehrere ankreuzt, will nur die letzte Antwort.
      if (abfrage === this.abfrage) {
        this.hinderung.set(undefined);
        this.vorschau.set(vorschau);
      }
    } catch (fehler) {
      if (abfrage === this.abfrage) {
        this.vorschau.set(undefined);
        this.melde(fehler, (grund) => this.hinderung.set(grund));
      }
    }
  }

  protected readonly speichere = async () => {
    const ziel = this.ziel();
    const inhalt = { ...this.wunsch(), sichtBestaetigt: this.nachgefragt() || undefined };
    try {
      await ('ordner' in ziel
        ? this.aenderung.sende('put', '/api/ordner/{id}/beschraenkung', {
            pfad: { id: ziel.ordner },
            inhalt,
          })
        : this.aenderung.sende('put', '/api/dokumente/{nummer}/beschraenkung', {
            pfad: { nummer: ziel.nummer },
            inhalt,
          }));
    } catch (fehler) {
      this.nachgefragt.set(fehler instanceof HttpErrorResponse && fehler.status === 409);
      this.melde(fehler, () => {
        throw fehler;
      });
      return;
    }
    this.gespeichert.emit();
  };

  private wunsch() {
    return { vorher: this.regel(), nachher: this.entwurf() };
  }

  /** Ist der Stand veraltet, hilft nur neu laden. */
  private melde(fehler: unknown, sonst: (grund: Angabe) => void) {
    if (fehler instanceof HttpErrorResponse && fehler.status === 412) {
      this.veraltet.emit(fehlertext(fehler));
    } else {
      sonst(fehlertext(fehler));
    }
  }
}
