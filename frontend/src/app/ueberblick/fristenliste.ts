import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { components } from '../api/beschreibung';
import { besitzerVon } from '../dokumente/besitzer';
import { Texte } from '../sprache/texte';

export type Frist = components['schemas']['Frist'];

/** Fristen untereinander, jede mit dem Link zu ihrer Stelle im Dokument. */
@Component({
  selector: 'app-fristenliste',
  imports: [RouterLink],
  template: `
    <ul>
      @for (frist of fristen(); track frist.angabe.id) {
        <li>
          <p class="tag">
            <strong>{{ texte.kalendertag(frist.tag) }}</strong>
            <span class="neben" [class.vorbei]="frist.tage < 0">{{
              frist.tage < 0
                ? t('frist.vorbei', { tage: -frist.tage })
                : t('frist.in', { tage: frist.tage })
            }}</span>
          </p>
          <div class="was">
            <a
              [routerLink]="['/dokumente', frist.dokument.nummer]"
              [queryParams]="{
                seite: frist.angabe.seite,
                stelle: frist.angabe.anfang + '-' + frist.angabe.ende,
              }"
              ><bdi>{{ frist.dokument.titel }}</bdi></a
            >
            <p>
              <bdi>{{ frist.angabe.bezeichnung ?? t('fakt.art.frist') }}</bdi>
              @if (frist.betrag; as betrag) {
                · <bdi class="betrag">{{ betrag.wert }}</bdi>
              }
            </p>
            <p class="neben">{{ wem(frist) }}</p>
            @if (frist.angabe.pruefung === 'OFFEN' || frist.betrag?.pruefung === 'OFFEN') {
              <p class="neben">{{ t('frist.abgelesen') }}</p>
            }
          </div>
        </li>
      }
    </ul>
  `,
  styleUrl: './fristenliste.css',
  host: { style: 'display: block; width: 100%' },
})
export class Fristenliste {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  readonly fristen = input.required<readonly Frist[]>();

  protected wem({ dokument }: Frist) {
    const wer = besitzerVon(dokument, this.texte);
    return dokument.absender ? `${dokument.absender} · ${wer}` : wer;
  }
}
