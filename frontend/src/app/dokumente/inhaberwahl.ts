import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Aenderung, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

type Wem = NonNullable<components['schemas']['Inhaberwahl']['wem']>;

let anzahl = 0;

/** Sagt, wem eine Nummer gehört: einer oder mehreren Personen, den Besitzern des Dokuments oder niemandem. */
@Component({
  selector: 'app-inhaberwahl',
  imports: [Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <fieldset [attr.aria-describedby]="id + '-hilfe'">
        <legend>{{ t('fakt.wem.frage') }}</legend>
        <p class="neben" [id]="id + '-hilfe'">{{ t('fakt.wem.hilfe') }}</p>
        @for (person of personen.hasValue() ? personen.value() : []; track person.id) {
          <label>
            <input
              type="checkbox"
              [checked]="gewaehlte().includes(person.id)"
              (change)="waehlePerson(person.id)"
            />
            <bdi>{{ person.name }}</bdi>
          </label>
        }
        <label>
          <input type="checkbox" [checked]="wem() === 'BESITZER'" (change)="waehle('BESITZER')" />
          {{ t('fakt.wem.besitzer') }}
        </label>
        <label>
          <input type="checkbox" [checked]="wem() === 'NIEMAND'" (change)="waehle('NIEMAND')" />
          <span
            >{{ t('fakt.wem.niemand') }}
            <span class="neben">{{ t('fakt.wem.niemandHilfe') }}</span></span
          >
        </label>
        @if (zugeordnet()) {
          <label>
            <input
              type="checkbox"
              [checked]="wem() === 'AUTOMATISCH'"
              (change)="waehle('AUTOMATISCH')"
            />
            {{ t('fakt.wem.automatisch') }}
          </label>
        }
      </fieldset>
      @if (weitere(); as weitere) {
        <label class="gleiche">
          <input
            type="checkbox"
            [checked]="auchGleiche()"
            (change)="auchGleiche.set(!auchGleiche())"
          />
          <span
            >{{ t('fakt.wem.gleiche', { anzahl: weitere.anzahl }) }}
            <span class="neben"
              ><bdi>{{ weitere.titel }}</bdi></span
            ></span
          >
        </label>
      }
      <button type="submit" app-knopf>{{ t('allgemein.speichern') }}</button>
    </form>
  `,
  styleUrl: './inhaberwahl.css',
})
export class Inhaberwahl {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  /** Nummer des Dokuments. */
  readonly dokument = input.required<number>();
  /** Id der Angabe. */
  readonly fakt = input.required<string>();
  /** Jemand hat das schon einmal festgelegt, dann lässt es sich zurücknehmen. */
  readonly zugeordnet = input(false);
  readonly gespeichert = output();

  protected readonly id = `inhaberwahl-${++anzahl}`;
  protected readonly personen = lies('/api/personen/namen');
  private readonly gleiche = lies('/api/dokumente/{nummer}/fakten/{id}/gleiche', () => ({
    pfad: { nummer: this.dokument(), id: this.fakt() },
  }));

  protected readonly wem = signal<Wem | undefined>(undefined);
  protected readonly gewaehlte = signal<readonly string[]>([]);
  protected readonly auchGleiche = signal(false);

  /** Andere Dokumente mit dieser Nummer. Von selbst ändert sich dort nichts. */
  protected readonly weitere = computed(() => {
    const gleiche = this.gleiche.hasValue() ? this.gleiche.value() : undefined;
    return gleiche?.anzahl
      ? {
          anzahl: gleiche.anzahl,
          titel: this.t('fakt.wem.gleicheTitel', {
            titel: gleiche.titel.join(', '),
            anzahl: gleiche.anzahl - gleiche.titel.length,
          }),
        }
      : undefined;
  });

  /** Mehrere Personen gehen zusammen, alles andere schließt sich aus. */
  protected waehlePerson(id: string) {
    this.gewaehlte.update((bisher) =>
      bisher.includes(id) ? bisher.filter((andere) => andere !== id) : [...bisher, id],
    );
    this.wem.set(this.gewaehlte().length ? 'PERSONEN' : undefined);
  }

  protected waehle(wem: Wem) {
    this.gewaehlte.set([]);
    this.wem.update((bisher) => (bisher === wem ? undefined : wem));
  }

  /** Ohne Auswahl sagt das Backend, was fehlt. */
  protected readonly speichere = async () => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/fakten/{id}/inhaber', {
      pfad: { nummer: this.dokument(), id: this.fakt() },
      inhalt: {
        wem: this.wem(),
        personen: this.wem() === 'PERSONEN' ? [...this.gewaehlte()] : undefined,
        auchGleiche: this.auchGleiche() || undefined,
      },
    });
    this.gespeichert.emit();
  };
}
