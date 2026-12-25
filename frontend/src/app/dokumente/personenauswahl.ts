import { Component, inject, input, output } from '@angular/core';
import { lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Texte } from '../sprache/texte';

/** Ids. */
interface Auswahl {
  readonly personen: string[];
  readonly gruppen: string[];
}

/** Personen und Gruppen zum Ankreuzen in einem Formular. */
@Component({
  selector: 'app-personenauswahl',
  template: `
    <fieldset>
      <legend>{{ t('beschraenkung.personen') }}</legend>
      @for (person of personen.hasValue() ? personen.value() : []; track person.id) {
        <label
          ><input
            type="checkbox"
            [checked]="auswahl().personen.includes(person.id)"
            (change)="geaendert.emit({ personen: umgeschaltet(auswahl().personen, person.id) })"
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
              [checked]="auswahl().gruppen.includes(gruppe.id)"
              (change)="geaendert.emit({ gruppen: umgeschaltet(auswahl().gruppen, gruppe.id) })"
            />
            <span>{{ mitMitgliedern(gruppe) }}</span></label
          >
        }
      </fieldset>
    }
  `,
  styleUrl: './auswahlfelder.css',
  styles: `
    :host {
      display: contents;
    }
  `,
})
export class Personenauswahl {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly auswahl = input.required<Auswahl>();
  /** Nur, was sich ändert. */
  readonly geaendert = output<Partial<Auswahl>>();

  protected readonly personen = lies('/api/personen/namen');
  protected readonly gruppen = lies('/api/gruppen/namen');

  protected umgeschaltet(ids: readonly string[], id: string) {
    return ids.includes(id) ? ids.filter((eine) => eine !== id) : [...ids, id];
  }

  protected mitMitgliedern({ name, mitglieder }: components['schemas']['Gruppe']) {
    return mitglieder.length
      ? this.t('beschraenkung.gruppeMit', {
          name,
          mitglieder: this.texte.aufzaehlung(mitglieder.map((eines) => eines.name)),
        })
      : this.t('beschraenkung.gruppeLeer', { name });
  }
}
