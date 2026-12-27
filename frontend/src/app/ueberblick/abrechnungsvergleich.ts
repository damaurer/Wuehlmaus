import { Component, computed, inject, input, linkedSignal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

type Vergleich = components['schemas']['Abrechnungsvergleich'];
type Wert = components['schemas']['Vergleichswert'];

/** Fällt nichts auf und gibt es keine Summe, stehen erst einmal so viele Werte da. */
const OHNE_AUFFAELLIGES = 3;

/** Was in einer Abrechnung und ihrem Vorgänger steht, jeder Wert mit beiden Fundstellen. */
@Component({
  selector: 'app-abrechnungsvergleich',
  imports: [Knopf, RouterLink],
  template: `
    @let v = vergleich();
    <p class="neben">
      {{ zeitraum(v.zeitraum) }}<br />
      {{ t('vergleich.vorgaenger') }}
      <a [routerLink]="['/dokumente', v.vorgaenger.nummer]"
        ><bdi>{{ v.vorgaenger.titel }}</bdi></a
      >, {{ zeitraum(v.zeitraumVorher) }}
    </p>
    @if (v.verschiedenLang) {
      <p class="hinweis">
        <strong>{{ t('vergleich.verschiedenLang') }}.</strong>
        {{ t('vergleich.verschiedenLang.erklaerung') }}
      </p>
    }
    <ul>
      @for (wert of gezeigt(); track wert.name + wert.einheit) {
        <li [class.haupt]="wert.hauptwert">
          <span class="name">
            <bdi>{{ wert.name }}</bdi>
            @if (wert.auffaellig) {
              <span class="auffaellig">{{ t('vergleich.auffaellig') }}</span>
            }
          </span>
          <span class="wert">
            <span class="neben">{{ t('vergleich.jetzt') }}</span>
            <a
              [routerLink]="['/dokumente', wert.jetzt.dokument]"
              [queryParams]="stelle(wert.jetzt)"
              [attr.aria-label]="ansehen(wert, wert.jetzt)"
              >{{ menge(wert, wert.jetzt.wert) }}</a
            >
          </span>
          <span class="wert">
            <span class="neben">{{ t('vergleich.vorher') }}</span>
            <a
              [routerLink]="['/dokumente', wert.vorher.dokument]"
              [queryParams]="stelle(wert.vorher)"
              [attr.aria-label]="ansehen(wert, wert.vorher)"
              >{{ menge(wert, wert.vorher.wert) }}</a
            >
          </span>
          <span class="aenderung">{{ aenderung(wert) }}</span>
        </li>
      }
    </ul>
    @if (v.werte.length > wichtige().length) {
      <button
        type="button"
        app-knopf
        [attr.aria-expanded]="alleOffen()"
        (click)="alleOffen.set(!alleOffen())"
      >
        {{
          alleOffen()
            ? t('vergleich.wenigerWerte')
            : t('vergleich.alleWerte', { anzahl: v.werte.length })
        }}
      </button>
    }
    @if (v.abgelesen) {
      <p class="neben">{{ t('vergleich.abgelesen') }}</p>
    }
  `,
  styleUrl: './abrechnungsvergleich.css',
})
export class Abrechnungsvergleich {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly vergleich = input.required<Vergleich>();

  protected readonly alleOffen = linkedSignal({
    source: () => this.vergleich().dokument.nummer,
    computation: () => false,
  });
  protected readonly wichtige = computed(() => {
    const { werte } = this.vergleich();
    const wichtige = werte.filter(({ auffaellig, hauptwert }) => auffaellig || hauptwert);
    return wichtige.length ? wichtige : werte.slice(0, OHNE_AUFFAELLIGES);
  });
  protected readonly gezeigt = computed(() =>
    this.alleOffen() ? this.vergleich().werte : this.wichtige(),
  );

  protected zeitraum({ von, bis, tage }: Vergleich['zeitraum']) {
    const angaben = { von: this.texte.kalendertag(von), bis: this.texte.kalendertag(bis) };
    return this.vergleich().verschiedenLang
      ? this.t('vergleich.zeitraumMitTagen', { ...angaben, tage })
      : this.t('vergleich.zeitraum', angaben);
  }

  protected stelle({ seite, anfang, ende }: Wert['jetzt']) {
    return { seite, stelle: `${anfang}-${ende}` };
  }

  protected menge({ einheit }: Wert, wert: number) {
    return einheit === 'EUR' ? this.texte.euro(wert) : `${this.texte.zahl(wert)} ${einheit}`;
  }

  protected ansehen(wert: Wert, stelle: Wert['jetzt']) {
    return this.t('vergleich.stelle', {
      name: wert.name,
      wert: this.menge(wert, stelle.wert),
      nummer: String(stelle.dokument),
    });
  }

  protected aenderung({ prozent }: Wert) {
    if (prozent === undefined) {
      return '';
    }
    const angaben = { prozent: Math.abs(prozent) };
    if (this.vergleich().verschiedenLang) {
      return prozent > 0
        ? this.t('vergleich.mehrAmTag', angaben)
        : prozent < 0
          ? this.t('vergleich.wenigerAmTag', angaben)
          : this.t('vergleich.gleichAmTag');
    }
    return prozent > 0
      ? this.t('vergleich.mehr', angaben)
      : prozent < 0
        ? this.t('vergleich.weniger', angaben)
        : this.t('vergleich.gleich');
  }
}
