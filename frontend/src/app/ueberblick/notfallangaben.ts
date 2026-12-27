import { Component, inject, input, output } from '@angular/core';
import { Aenderung } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Was eine Person selbst in ihre Notfallmappe schreibt. Mit dem Speichern ist die Mappe eingerichtet. */
@Component({
  selector: 'app-notfallangaben',
  imports: [Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      <div class="feld">
        <label for="notfall-zugangsdaten">{{ t('notfall.zugangsdaten') }}</label>
        <textarea
          id="notfall-zugangsdaten"
          name="zugangsdaten"
          rows="3"
          maxlength="2000"
          dir="auto"
          aria-describedby="notfall-zugangsdaten-hilfe"
          [value]="zugangsdaten() ?? ''"
        ></textarea>
        <p id="notfall-zugangsdaten-hilfe">{{ t('notfall.zugangsdaten.hilfe') }}</p>
      </div>
      <div class="feld">
        <label for="notfall-hinweise">{{ t('notfall.hinweise') }}</label>
        <textarea
          id="notfall-hinweise"
          name="hinweise"
          rows="3"
          maxlength="2000"
          dir="auto"
          aria-describedby="notfall-hinweise-hilfe"
          [value]="hinweise() ?? ''"
        ></textarea>
        <p id="notfall-hinweise-hilfe">{{ t('notfall.hinweise.hilfe') }}</p>
      </div>
      <div class="feld">
        <label class="wahl">
          <input
            type="checkbox"
            name="haushalt"
            value="ja"
            aria-describedby="notfall-haushalt-hilfe"
            [checked]="haushalt()"
          />
          {{ t('notfall.haushalt') }}
        </label>
        <p id="notfall-haushalt-hilfe">{{ t('notfall.haushalt.hilfe') }}</p>
      </div>
      <button app-knopf art="haupt">
        {{ neu() ? t('notfall.einrichten') : t('allgemein.speichern') }}
      </button>
    </form>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
    .feld {
      display: flex;
      flex-direction: column;
      gap: 4px;
      width: 100%;
    }
    label {
      font-weight: 500;
    }
    .wahl {
      display: flex;
      align-items: center;
      gap: 10px;
      min-height: var(--bedienhoehe);
    }
    input {
      flex: none;
      width: 1.25rem;
      height: 1.25rem;
    }
    textarea {
      width: 100%;
      padding: 10px 12px;
      color: inherit;
      background: var(--farbe-grund);
      border: 1px solid var(--farbe-rand);
      border-radius: var(--rundung);
      font: inherit;
      resize: vertical;
    }
    p {
      color: var(--farbe-nebentext);
      font-size: 0.875rem;
    }
  `,
})
export class Notfallangaben {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly neu = input(false);
  readonly zugangsdaten = input<string>();
  readonly hinweise = input<string>();
  readonly haushalt = input(false);
  readonly gespeichert = output();

  protected readonly speichere = async (werte: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/notfallmappe', {
      inhalt: {
        zugangsdaten: werte['zugangsdaten'],
        hinweise: werte['hinweise'],
        haushalt: werte['haushalt'] === 'ja',
      },
    });
    this.gespeichert.emit();
  };
}
