import { Component, computed, inject, input, output, signal } from '@angular/core';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Ausschnitt } from '../dokumente/ausschnitt';
import { Texte } from '../sprache/texte';
import { Bundeslandwahl } from './bundeslandwahl';

type Frist = components['schemas']['Frist'];
type Rechenweg = NonNullable<Frist['rechenweg']>;

const ZWEIFEL: Record<Rechenweg['zweifel'][number], Schluessel> = {
  UNGEPRUEFT: 'frist.einspruch.zweifel.UNGEPRUEFT',
  MEHRERE_TAGE: 'frist.einspruch.zweifel.MEHRERE_TAGE',
  BEREITSTELLUNG_FEHLT: 'frist.einspruch.zweifel.BEREITSTELLUNG_FEHLT',
  BUNDESLAND_FEHLT: 'frist.einspruch.zweifel.BUNDESLAND_FEHLT',
};

/** Wie die App auf das Ende einer Einspruchsfrist kommt, was daran unsicher ist und was sich dazu angeben lässt. */
@Component({
  selector: 'app-einspruch',
  imports: [Ausschnitt, Bundeslandwahl, Eingabe, Formular, Knopf],
  templateUrl: './einspruch.html',
  styleUrl: './einspruch.css',
})
export class Einspruch {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly tag = this.texte.kalendertag;
  private readonly aenderung = inject(Aenderung);

  readonly frist = input.required<Frist>();
  readonly weg = input.required<Rechenweg>();
  /** Aus, wenn die Stelle im Bescheid schon daneben zu sehen ist. */
  readonly ausschnitt = input(true);
  readonly geaendert = output<void>();

  protected readonly angeben = signal(false);
  protected readonly zweifel = computed(() => this.weg().zweifel.map((eines) => ZWEIFEL[eines]));
  protected readonly landFehlt = computed(() => this.weg().zweifel.includes('BUNDESLAND_FEHLT'));

  protected readonly setzeTag = async ({ tag }: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/bereitstellung', {
      pfad: { nummer: this.frist().dokument.nummer },
      inhalt: { tag: tag || undefined },
    });
    this.angeben.set(false);
    this.geaendert.emit();
  };
}
