import {
  Component,
  type ElementRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Dateiweg = components['schemas']['Dateiweg'];

const NACHSEHEN = 2000;

/** Wohin die Datei gezogen ist. Rückgängig machen lässt sich, was sie an ihren jetzigen Ort gebracht hat. */
@Component({
  selector: 'app-umzuege',
  imports: [Knopf],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('bewegung.titel') }}</h2>
    @if (meldung(); as text) {
      <p role="alert">{{ t(text) }}</p>
    }
    <ol>
      @for (weg of bewegungen(); track weg.id) {
        <li>
          <p>
            <bdi>{{
              t(weg.vonBestand ? 'bewegung.vonBestand' : 'bewegung.von', { pfad: weg.von })
            }}</bdi>
          </p>
          <p>
            <bdi>{{
              t(weg.nachBestand ? 'bewegung.nachBestand' : 'bewegung.nach', { pfad: weg.nach })
            }}</bdi>
          </p>
          <p class="neben">{{ wann(weg) }}</p>
          @switch (weg.zustand) {
            @case ('GEPLANT') {
              <p role="status">{{ t('bewegung.geplant') }}</p>
            }
            @case ('GESCHEITERT') {
              <p class="hinweis">{{ t('bewegung.gescheitert') }}</p>
            }
            @case ('ZURUECKGENOMMEN') {
              <p class="neben">{{ t('bewegung.zurueckgenommen') }}</p>
            }
          }
          @if (weg.ruecknehmbar) {
            <button
              type="button"
              app-knopf
              [attr.aria-label]="t('bewegung.zuruecklegenNach', { pfad: weg.von })"
              [attr.aria-disabled]="inArbeit()"
              (click)="legeZurueck(weg)"
            >
              {{ t('bewegung.zuruecklegen') }}
            </button>
          }
        </li>
      }
    </ol>
  `,
  styleUrl: './umzuege.css',
})
export class Umzuege {
  private readonly texte = inject(Texte);
  private readonly aenderung = inject(Aenderung);
  protected readonly t = this.texte.t;

  readonly nummer = input.required<number>();
  /** Der letzte zuerst. */
  readonly bewegungen = input.required<Dateiweg[]>();
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();

  protected readonly inArbeit = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');
  private readonly unterwegs = computed(() =>
    this.bewegungen().some(({ zustand }) => zustand === 'GEPLANT'),
  );

  constructor() {
    effect((aufraeumen) => {
      if (this.unterwegs()) {
        const uhr = setInterval(() => this.veraltet.emit(), NACHSEHEN);
        aufraeumen(() => clearInterval(uhr));
      }
    });
  }

  protected wann({ am, person }: Dateiweg) {
    const zeitpunkt = this.texte.zeitpunkt(am);
    return person
      ? this.t('bewegung.vonPerson', { zeitpunkt, name: person })
      : this.t('bewegung.vonSelbst', { zeitpunkt });
  }

  protected async legeZurueck({ id }: Dateiweg) {
    if (this.inArbeit()) {
      return;
    }
    this.inArbeit.set(true);
    this.meldung.set(undefined);
    try {
      await this.aenderung.sende(
        'post',
        '/api/dokumente/{nummer}/bewegungen/{bewegung}/ruecknahme',
        { pfad: { nummer: this.nummer(), bewegung: id } },
      );
      // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
      this.ueberschrift().nativeElement.focus();
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    } finally {
      this.inArbeit.set(false);
      this.veraltet.emit();
    }
  }
}
