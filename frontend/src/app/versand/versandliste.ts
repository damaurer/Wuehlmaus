import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';
import { Texte } from '../sprache/texte';

export type Versandeintrag = components['schemas']['Versandeintrag'];

const ZUSTAENDE: Record<Versandeintrag['zustand'], Schluessel> = {
  OFFEN: 'versand.zustand.offen',
  WARTET: 'versand.zustand.wartet',
  LAEUFT: 'versand.zustand.laeuft',
  GESENDET: 'versand.zustand.gesendet',
  UNKLAR: 'versand.zustand.unklar',
};

/** Wie es um eine E-Mail steht. */
export function zustandstext({
  zustand,
  fehler,
}: Pick<Versandeintrag, 'zustand' | 'fehler'>): Schluessel {
  return zustand === 'OFFEN' && fehler ? 'versand.zustand.gescheitert' : ZUSTAENDE[zustand];
}

/** Ob die Person sich darum noch kümmern sollte. */
export function istAuffaellig({ zustand, fehler }: Pick<Versandeintrag, 'zustand' | 'fehler'>) {
  return zustand === 'UNKLAR' || (zustand === 'OFFEN' && !!fehler);
}

/** Eigene E-Mails, jede mit ihrem Stand. */
@Component({
  selector: 'app-versandliste',
  imports: [RouterLink],
  template: `
    <ul>
      @for (email of eintraege(); track email.id) {
        <li>
          <a [routerLink]="['/versand', email.id]">
            <span class="text">
              <strong
                ><bdi>{{ email.betreff }}</bdi></strong
              >
              <span class="neben">{{ t('versand.an', { adresse: email.empfaenger }) }}</span>
              <span class="neben">
                {{ texte.zeitpunkt(email.am) }}
                @if (email.anhaenge) {
                  · {{ t('versand.anhaenge', { anzahl: email.anhaenge }) }}
                }
              </span>
            </span>
            <span class="zustand" [class.auffaellig]="istAuffaellig(email)">{{
              t(zustandstext(email))
            }}</span>
          </a>
        </li>
      }
    </ul>
  `,
  styleUrls: ['../ueberblick/ueberblick.css', '../ueberblick/vertraege.css', './versand.css'],
})
export class Versandliste {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly zustandstext = zustandstext;
  protected readonly istAuffaellig = istAuffaellig;

  readonly eintraege = input.required<readonly Versandeintrag[]>();
}
