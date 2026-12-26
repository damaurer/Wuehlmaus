import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { components } from '../api/beschreibung';
import { Texte } from '../sprache/texte';
import { kostenText } from './vertragstexte';

type Erhoehung = components['schemas']['Preiserhoehung'];

/** Was ein Vertrag jetzt und vorher kostet und woher die App das weiß. */
@Component({
  selector: 'app-preiserhoehung',
  imports: [RouterLink],
  template: `
    @let p = preis();
    <p>
      <strong>{{
        t('vergleich.preis', { jetzt: kosten(p.jetzt.wert), vorher: kosten(p.vorher.wert) })
      }}</strong>
      <span class="mehr">{{ t('vergleich.mehr', { prozent: p.prozent }) }}</span>
    </p>
    <p class="neben">
      {{ t('vergleich.preis.seit', { quelle: p.quelle, tag: texte.kalendertag(p.seit) }) }}
    </p>
    @if (p.kuendbarBis) {
      <p class="hinweis">
        {{ t('vergleich.preis.kuendbar', { tag: texte.kalendertag(p.kuendbarBis) }) }}
      </p>
    }
    @if (p.abgelesen) {
      <p class="neben">{{ t('vergleich.abgelesen') }}</p>
    }
    <p class="wege">
      @if (p.quelle === 'BUCHUNGEN') {
        <a
          [routerLink]="['/dokumente', p.jetzt.dokument]"
          [attr.aria-label]="t('vergleich.preis.buchungen.zu', { name: p.name })"
          >{{ t('vergleich.preis.buchungen') }}</a
        >
      } @else {
        <a
          [routerLink]="['/dokumente', p.jetzt.dokument]"
          [queryParams]="stelle(p.jetzt)"
          [attr.aria-label]="t('vergleich.preis.neu.zu', { name: p.name })"
          >{{ t('vergleich.preis.neu') }}</a
        >
        <a
          [routerLink]="['/dokumente', p.vorher.dokument]"
          [queryParams]="stelle(p.vorher)"
          [attr.aria-label]="t('vergleich.preis.alt.zu', { name: p.name })"
          >{{ t('vergleich.preis.alt') }}</a
        >
      }
      <a
        [routerLink]="['/ueberblick/vertraege', p.dokument.nummer]"
        [attr.aria-label]="t('vergleich.preis.vertrag.zu', { name: p.name })"
        >{{ t('vergleich.preis.vertrag') }}</a
      >
    </p>
  `,
  styleUrl: './preiserhoehung.css',
})
export class Preiserhoehung {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly preis = input.required<Erhoehung>();

  protected kosten(wert: number) {
    const { takt } = this.preis();
    return takt ? kostenText({ betrag: wert, takt }, this.texte) : this.texte.euro(wert);
  }

  protected stelle({ seite, anfang, ende }: Erhoehung['jetzt']) {
    return { seite, stelle: `${anfang}-${ende}` };
  }
}
