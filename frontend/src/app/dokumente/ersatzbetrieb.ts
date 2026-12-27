import { Component, computed, inject, input } from '@angular/core';
import type { components } from '../api/beschreibung';
import { type Angabe, Texte, angabe } from '../sprache/texte';

/** Seit wann das eingestellte LLM fehlt und was deshalb liegen bleibt. Ohne Angaben ist nichts zu sehen. */
@Component({
  selector: 'app-ersatzbetrieb',
  template: `
    @if (saetze().length) {
      <div class="stand">
        @for (satz of saetze(); track satz.schluessel) {
          <p>{{ t(satz) }}</p>
        }
      </div>
    }
  `,
  styles: `
    :host:empty {
      display: none;
    }
    .stand {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }
  `,
})
export class Ersatzbetrieb {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly stand = input<components['schemas']['Ersatzstand']>();

  protected readonly saetze = computed((): Angabe[] => {
    const stand = this.stand();
    if (!stand) {
      return [];
    }
    const { fehltSeit, uebernimmtAb, uebernommen, einordnen, auslesen, nachpruefen, llmPc } = stand;
    const saetze = llmPc
      ? this.schlaeft(llmPc)
      : [
          fehltSeit
            ? angabe('ersatzbetrieb.fehltSeit', { zeit: this.texte.zeitpunkt(fehltSeit) })
            : angabe('ersatzbetrieb.ohneLlm'),
        ];
    if (einordnen) {
      saetze.push(
        uebernommen
          ? angabe('ersatzbetrieb.ordnetEin', { anzahl: einordnen })
          : angabe('ersatzbetrieb.wartenAufOrdner', { anzahl: einordnen }),
      );
      if (uebernimmtAb && !uebernommen) {
        saetze.push(
          angabe('ersatzbetrieb.uebernimmtAb', { zeit: this.texte.zeitpunkt(uebernimmtAb) }),
        );
      }
    }
    if (nachpruefen) {
      saetze.push(
        fehltSeit || llmPc
          ? angabe('ersatzbetrieb.nachpruefen', { anzahl: nachpruefen })
          : angabe('ersatzbetrieb.nachpruefenOhneLlm', { anzahl: nachpruefen }),
      );
    }
    if (auslesen) {
      saetze.push(angabe('ersatzbetrieb.auslesen', { anzahl: auslesen }));
    }
    return saetze;
  });

  private schlaeft({ faehrtHoch, weckenAb, taeglichUm }: components['schemas']['LlmPc']): Angabe[] {
    if (faehrtHoch) {
      return [angabe('ersatzbetrieb.pcFaehrtHoch')];
    }
    return [
      angabe('ersatzbetrieb.pcSchlaeft'),
      weckenAb && taeglichUm
        ? angabe('ersatzbetrieb.wecktAb', { anzahl: weckenAb, uhrzeit: taeglichUm })
        : angabe('ersatzbetrieb.wecktNurFrage'),
    ];
  }
}
