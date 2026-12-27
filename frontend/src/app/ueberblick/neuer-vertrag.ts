import { Component, computed, inject } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';
import { Vertragsfelder } from './vertragsfelder';
import { handangaben } from './vertragstexte';

const GEMEINSAM = 'gemeinsam';

/** Ein Vertrag, zu dem es kein Dokument gibt. Danach öffnet er sich. */
@Component({
  selector: 'app-neuer-vertrag',
  imports: [Formular, Knopf, RouterLink, Seite, Vertragsfelder],
  template: `
    <app-seite [titel]="t('vertrag.neu')">
      <a aktionen app-knopf routerLink="/ueberblick/vertraege">{{ t('vertrag.zurueck') }}</a>
      <p>{{ t('vertrag.neu.erklaerung') }}</p>
      <form [app-formular]="speichere">
        <app-vertragsfelder [name]="name" />
        <div class="feld">
          <label for="vertrag-besitzer">{{ t('vertrag.wem') }}</label>
          <select id="vertrag-besitzer" name="besitzer">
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
  styleUrl: '../dokumente/ordnerwahl.css',
  styles: `
    p {
      font-weight: inherit;
    }
  `,
})
export class NeuerVertrag {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly ich = inject(Anmeldung).person;

  /** Wer ihn von einer anderen Seite aus anlegt, kennt oft schon den Namen. */
  protected readonly name = inject(ActivatedRoute).snapshot.queryParamMap.get('name') ?? '';
  protected readonly gemeinsam = GEMEINSAM;
  private readonly personen = lies('/api/personen/namen');
  protected readonly andere = computed(() =>
    this.personen.hasValue() ? this.personen.value().filter((p) => p.id !== this.ich()?.id) : [],
  );

  protected readonly speichere = async (werte: Record<string, string>) => {
    const besitzer = werte['besitzer'];
    const { nummer } = await this.aenderung.sende('post', '/api/vertraege', {
      inhalt: {
        angaben: handangaben(werte),
        gemeinsam: besitzer === GEMEINSAM,
        besitzer: besitzer && besitzer !== GEMEINSAM ? besitzer : undefined,
      },
    });
    await this.router.navigate(['/ueberblick/vertraege', nummer]);
  };
}
