import { Component, computed, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';
import { Notizfeld } from './notizfeld';

const GEMEINSAM = 'gemeinsam';

/** Etwas festhalten, zu dem es kein Dokument gibt. Danach öffnet sich die Notiz. */
@Component({
  selector: 'app-neue-notiz',
  imports: [Formular, Knopf, Notizfeld, RouterLink, Seite],
  template: `
    <app-seite [titel]="t('notiz.neu')">
      <a aktionen app-knopf routerLink="/dokumente">{{ t('dokument.zurueckZurListe') }}</a>
      <p>{{ t('notiz.erklaerung') }}</p>
      <form [app-formular]="speichere">
        <app-notizfeld />
        <div class="feld">
          <label for="notiz-besitzer">{{ t('dokument.besitzer') }}</label>
          <select id="notiz-besitzer" name="besitzer">
            <option value="">{{ t('notiz.mir') }}</option>
            <option [value]="gemeinsam">{{ t('dokument.alleGemeinsam') }}</option>
            @for (person of andere(); track person.id) {
              <option [value]="person.id">{{ person.name }}</option>
            }
          </select>
        </div>
        <button type="submit" app-knopf art="haupt">{{ t('allgemein.speichern') }}</button>
      </form>
    </app-seite>
  `,
  styleUrl: './ordnerwahl.css',
  styles: `
    p {
      font-weight: inherit;
    }
  `,
})
export class NeueNotiz {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly ich = inject(Anmeldung).person;

  protected readonly gemeinsam = GEMEINSAM;
  private readonly personen = lies('/api/personen/namen');
  protected readonly andere = computed(() =>
    this.personen.hasValue() ? this.personen.value().filter((p) => p.id !== this.ich()?.id) : [],
  );

  protected readonly speichere = async ({ text, besitzer }: Record<string, string>) => {
    const { nummer } = await this.aenderung.sende('post', '/api/notizen', {
      inhalt: {
        text,
        gemeinsam: besitzer === GEMEINSAM,
        besitzer: besitzer && besitzer !== GEMEINSAM ? besitzer : undefined,
      },
    });
    await this.router.navigate(['/dokumente', nummer]);
  };
}
