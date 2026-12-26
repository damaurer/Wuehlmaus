import { Component, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { geld } from './geld';

type Buchung = components['schemas']['Kontobuchung'];
type Rechnung = Pick<components['schemas']['Dokument'], 'nummer' | 'titel'>;

export interface Paar {
  readonly rechnung: Rechnung;
  readonly buchung: Buchung;
}

/** Buchungen vom Konto neben der Rechnung, die sie bezahlt haben könnten oder bezahlt haben. */
@Component({
  selector: 'app-buchungsvorschlaege',
  imports: [Knopf, RouterLink],
  template: `
    <div role="alert">
      @if (fehler()) {
        <p class="hinweis">{{ t(fehler()) }}</p>
      }
    </div>
    <ul>
      @for (paar of paare(); track paar.rechnung.nummer + paar.buchung.vorgang) {
        <li>
          <div class="was">
            @if (mitRechnung()) {
              <a [routerLink]="['/ueberblick/rechnungen', paar.rechnung.nummer]"
                ><bdi>{{ paar.rechnung.titel }}</bdi></a
              >
            }
            <span>
              <strong>{{ betrag(paar.buchung) }}</strong>
              {{ t('konten.am', { tag: texte.kalendertag(paar.buchung.tag) }) }}
              @if (paar.buchung.name) {
                · <bdi>{{ paar.buchung.name }}</bdi>
              }
            </span>
            @if (paar.buchung.zweck) {
              <bdi class="neben">{{ paar.buchung.zweck }}</bdi>
            }
          </div>
          <div class="knoepfe">
            @if (!zugeordnet()) {
              <button
                type="button"
                app-knopf
                [attr.aria-label]="t('konten.passt.zu', { titel: paar.rechnung.titel })"
                (click)="entscheide(paar, true)"
              >
                {{ t('konten.passt') }}
              </button>
            }
            <button
              type="button"
              app-knopf
              [attr.aria-label]="t('konten.passtNicht.zu', { titel: paar.rechnung.titel })"
              (click)="entscheide(paar, false)"
            >
              {{ t('konten.passtNicht') }}
            </button>
          </div>
        </li>
      }
    </ul>
  `,
  styleUrl: './buchungsvorschlaege.css',
})
export class Buchungsvorschlaege {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly paare = input.required<readonly Paar[]>();
  /** Auf der Seite der Rechnung steht ihr Titel schon da. */
  readonly mitRechnung = input(false);
  /** Diese Buchungen gelten schon als Bezahlung. */
  readonly zugeordnet = input(false);
  readonly entschieden = output<Angabe>();

  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);

  protected betrag({ betrag, waehrung }: Buchung) {
    return geld(this.texte, Math.abs(betrag), waehrung);
  }

  protected async entscheide({ rechnung, buchung }: Paar, passt: boolean) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/buchungen/{vorgang}', {
        pfad: { nummer: rechnung.nummer, vorgang: buchung.vorgang },
        inhalt: { passt },
      });
      this.entschieden.emit(
        passt
          ? angabe('frist.bezahlt.gemeldet', { titel: rechnung.titel })
          : angabe('konten.passtNicht.gemeldet', { titel: rechnung.titel }),
      );
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }
}
