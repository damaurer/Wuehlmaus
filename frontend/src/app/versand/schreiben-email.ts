import { Component, computed, inject, linkedSignal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { SCHREIBEN, artAus } from '../schreiben/arten';
import { Texte } from '../sprache/texte';
import { Empfaengerliste, sichereAdresse } from './empfaengerliste';
import { type Anhang, Versandfelder, versandangaben } from './versandfelder';

/**
 * Schreibt die E-Mail zu einer Kündigung oder einem anderen Schreiben und schlägt vor, an wen sie geht. Danach öffnet sich
 * die Vorschau, hinaus geht noch nichts. Mit `fassung` geht genau diese hinaus, sonst der Entwurf, wie er gerade ist.
 */
@Component({
  selector: 'app-schreiben-email',
  imports: [Empfaengerliste, Formular, Knopf, RouterLink, Seite, Versandfelder],
  template: `
    <app-seite [titel]="t('schreiben.senden')">
      @if (art(); as eine) {
        <a
          aktionen
          app-knopf
          [routerLink]="['/dokumente', nummer(), 'schreiben', eine.toLowerCase()]"
          >{{ t('schreiben.zumSchreiben') }}</a
        >
      }
      <div role="alert">
        @if (vorschlag.error() ?? ansicht.error(); as fehler) {
          <p>{{ t(fehlertext(fehler)) }}</p>
        } @else if (!art() || (ansicht.hasValue() && !schreiben())) {
          <p>{{ t('fehler.nichtGefunden') }}</p>
        }
      </div>
      @if (vorschlag.hasValue() && ansicht.hasValue() && schreiben(); as anhang) {
        @if (ansicht.value().form; as form) {
          <p [class.hinweis]="form.vorgabe !== 'TEXTFORM'">{{ t(form.text) }}</p>
        }
        <app-empfaengerliste
          [vorschlaege]="vorschlag.value().empfaenger"
          [ohne]="t('schreiben.senden.ohneVorschlag')"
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
  styleUrl: './empfaengerliste.css',
})
export class SchreibenEmail {
  protected readonly t = inject(Texte).t;
  protected readonly fehlertext = fehlertext;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly fragen = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly nummer = computed(() => Number(this.fragen().get('dokument')) || 0);
  protected readonly art = computed(() => artAus(this.fragen().get('art')));
  private readonly fassung = computed(() => this.fragen().get('fassung') ?? undefined);

  private readonly pfad = () => {
    const art = this.art();
    return art && { pfad: { nummer: this.nummer(), art } };
  };
  protected readonly ansicht = lies('/api/dokumente/{nummer}/schreiben/{art}', this.pfad);
  protected readonly vorschlag = lies('/api/dokumente/{nummer}/schreiben/{art}/versand', this.pfad);
  /** Was in jedem Fall mitgeht. */
  protected readonly schreiben = computed((): Anhang | undefined => {
    if (!this.ansicht.hasValue()) {
      return undefined;
    }
    const { abgelegte, art } = this.ansicht.value();
    const fassung = this.fassung();
    const name = fassung
      ? abgelegte.find(({ id }) => id === fassung)?.name
      : this.t(SCHREIBEN[art].name);
    return name === undefined ? undefined : { dokument: this.nummer(), fassung, name };
  });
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
          inhalt: versandangaben(werte, [this.schreiben()!, ...this.anhaenge()]),
        })
      : await this.aenderung.sende('post', '/api/dokumente/{nummer}/schreiben/{art}/versand', {
          pfad: { nummer: this.nummer(), art: this.art()! },
          inhalt: versandangaben(werte, this.anhaenge()),
        });
    await this.router.navigate(['/versand', id]);
  };
}
