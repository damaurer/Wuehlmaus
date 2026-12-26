import { Component, computed, inject, linkedSignal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';
import { Empfaengerliste, sichereAdresse } from './empfaengerliste';
import { type Anhang, Versandfelder, versandangaben } from './versandfelder';

/**
 * Schreibt die E-Mail zu einem ausgefüllten Formular und schlägt vor, an wen sie geht. Danach öffnet sich die Vorschau,
 * hinaus geht noch nichts. Mit `fassung` geht genau diese hinaus, sonst das Formular, wie es gerade ausgefüllt ist.
 */
@Component({
  selector: 'app-formular-email',
  imports: [Empfaengerliste, Formular, Knopf, RouterLink, Seite, Versandfelder],
  template: `
    <app-seite [titel]="t('formular.senden')">
      <a aktionen app-knopf [routerLink]="['/dokumente', nummer(), 'formular']">{{
        t('versand.anhang.zumFormular')
      }}</a>
      <div role="alert">
        @if (vorschlag.error() ?? einzelheiten.error() ?? ansicht.error(); as fehler) {
          <p>{{ t(fehlertext(fehler)) }}</p>
        } @else if (fehlt()) {
          <p>{{ t('fehler.nichtGefunden') }}</p>
        }
      </div>
      @if (vorschlag.hasValue() && formular(); as anhang) {
        <app-empfaengerliste
          [vorschlaege]="vorschlag.value().empfaenger"
          [ohne]="t('formular.senden.ohneVorschlag')"
          (gewaehlt)="felder()?.nimmEmpfaenger($event)"
        />
        <form [app-formular]="speichere">
          <app-versandfelder
            [empfaenger]="vorgewaehlt()"
            [betreff]="vorschlag.value().betreff"
            [text]="vorschlag.value().text"
            [formular]="anhang"
            [(anhaenge)]="anhaenge"
          />
          <button type="submit" app-knopf art="haupt">{{ t('versand.weiter') }}</button>
        </form>
      }
    </app-seite>
  `,
  styles: `
    [role='alert']:empty {
      display: none;
    }
  `,
})
export class FormularEmail {
  protected readonly t = inject(Texte).t;
  protected readonly fehlertext = fehlertext;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly fragen = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly nummer = computed(() => Number(this.fragen().get('dokument')) || 0);
  private readonly fassung = computed(() => this.fragen().get('fassung') ?? undefined);
  private readonly trotzdem = computed(() => this.fragen().get('trotzdem') === 'true');

  private readonly fuerNummer = () => ({ pfad: { nummer: this.nummer() } });
  protected readonly einzelheiten = lies('/api/dokumente/{nummer}', this.fuerNummer);
  protected readonly vorschlag = lies('/api/dokumente/{nummer}/formular/versand', this.fuerNummer);
  protected readonly ansicht = lies('/api/dokumente/{nummer}/formular', () =>
    this.fassung() ? this.fuerNummer() : undefined,
  );
  /** Was in jedem Fall mitgeht. */
  protected readonly formular = computed((): Anhang | undefined => {
    const fassung = this.fassung();
    if (!this.einzelheiten.hasValue() || (fassung && !this.ansicht.hasValue())) {
      return undefined;
    }
    const name = fassung
      ? this.ansicht.value()?.fassungen.find(({ id }) => id === fassung)?.name
      : this.einzelheiten.value().dokument.titel;
    return name === undefined ? undefined : { dokument: this.nummer(), fassung, name };
  });
  protected readonly fehlt = computed(() => this.ansicht.hasValue() && !this.formular());
  protected readonly vorgewaehlt = computed(() =>
    this.vorschlag.hasValue() ? sichereAdresse(this.vorschlag.value().empfaenger) : '',
  );
  protected readonly anhaenge = linkedSignal<number, readonly Anhang[]>({
    source: this.nummer,
    computation: () => [],
  });
  protected readonly felder = viewChild(Versandfelder);

  protected readonly speichere = async (werte: Record<string, string>) => {
    const { id } = this.fassung()
      ? await this.aenderung.sende('post', '/api/versand', {
          inhalt: versandangaben(werte, [this.formular()!, ...this.anhaenge()]),
        })
      : await this.aenderung.sende('post', '/api/dokumente/{nummer}/formular/versand', {
          pfad: { nummer: this.nummer() },
          suche: { trotzdem: this.trotzdem() || undefined },
          inhalt: versandangaben(werte, this.anhaenge()),
        });
    await this.router.navigate(['/versand', id]);
  };
}
