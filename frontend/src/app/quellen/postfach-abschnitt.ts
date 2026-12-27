import { Component, computed, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { type Postfach, PostfachFormular } from './postfach-formular';
import { PostfachSenden } from './postfach-senden';

type Meldung =
  | 'postfach.geaendert'
  | 'postfach.abgerufen'
  | 'postfach.getrennt'
  | 'postfach.aeltere.haeltAn'
  | 'postfach.aeltere.gehtWeiter';

/** Was es unter „Quellen“ zu einem eigenen Postfach zu tun gibt. */
@Component({
  selector: 'app-postfach-abschnitt',
  imports: [Knopf, PostfachFormular, PostfachSenden, RouterLink],
  template: `
    @if (postfach().laeuft) {
      <p class="neben">{{ t('postfach.laeuft') }}</p>
    }
    <p>{{ t(aeltere()) }}</p>
    @if (postfach().aeltere.dokumente) {
      <a routerLink="/eingang">{{ t('postfach.aeltere.durchsehen') }}</a>
    }
    @if (postfach().zuGross) {
      <p class="neben">{{ t('postfach.zuGross', { anzahl: postfach().zuGross }) }}</p>
    }
    @if (postfach().uebersprungen) {
      <a
        routerLink="/quellen/uebersprungen"
        [queryParams]="{ postfach: postfach().id }"
        [attr.aria-label]="
          t('postfach.uebersprungenVon', {
            anzahl: postfach().uebersprungen,
            name: postfach().adresse,
          })
        "
        >{{ t('postfach.uebersprungen', { anzahl: postfach().uebersprungen }) }}</a
      >
    }
    <app-postfach-senden [postfach]="postfach()" (fertig)="fertig.emit($event)" />
    <div role="alert">
      @if (fehler()) {
        <p class="hinweis">{{ t(fehler()) }}</p>
      }
    </div>
    @if (offen() === 'trennen') {
      <p [id]="'trennen-' + postfach().id">{{ t('postfach.trennen.folge') }}</p>
      <div class="knoepfe" role="group" [attr.aria-labelledby]="'trennen-' + postfach().id">
        <button type="button" app-knopf (click)="trenne()">
          {{ t('postfach.trennen.bestaetigen') }}
        </button>
        <button type="button" app-knopf (click)="offen.set(undefined)">
          {{ t('allgemein.abbrechen') }}
        </button>
      </div>
    } @else {
      <div class="knoepfe">
        @if (aktiv()) {
          <button
            type="button"
            app-knopf
            [attr.aria-label]="t('postfach.abrufenVon', { name: postfach().adresse })"
            (click)="rufeAb()"
          >
            {{ t('postfach.abrufen') }}
          </button>
          @if (!postfach().aeltere.fertig) {
            <button
              type="button"
              app-knopf
              [attr.aria-label]="
                t(
                  postfach().aeltere.angehalten
                    ? 'postfach.aeltere.fortsetzenVon'
                    : 'postfach.aeltere.anhaltenVon',
                  { name: postfach().adresse }
                )
              "
              (click)="schalteAeltere()"
            >
              {{
                t(
                  postfach().aeltere.angehalten
                    ? 'postfach.aeltere.fortsetzen'
                    : 'postfach.aeltere.anhalten'
                )
              }}
            </button>
          }
        }
        <button
          type="button"
          app-knopf
          [attr.aria-label]="t('quellen.aendernVon', { name: postfach().adresse })"
          [attr.aria-expanded]="offen() === 'aendern'"
          (click)="oeffne('aendern')"
        >
          {{ t('quellen.aendern') }}
        </button>
        <button
          type="button"
          app-knopf
          [attr.aria-label]="t('postfach.trennenVon', { name: postfach().adresse })"
          (click)="oeffne('trennen')"
        >
          {{ t('postfach.trennen') }}
        </button>
      </div>
    }
    @if (offen() === 'aendern') {
      <app-postfach-formular [postfach]="postfach()" (gespeichert)="melde('postfach.geaendert')" />
    }
  `,
  styleUrl: './postfach-abschnitt.css',
})
export class PostfachAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly postfach = input.required<Postfach>();
  readonly aktiv = input.required<boolean>();
  /** Etwas ist geändert, und die Seite soll es sagen. */
  readonly fertig = output<Angabe>();

  protected readonly offen = signal<'aendern' | 'trennen' | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);

  /** Wie weit E-Mails nachgeholt sind, die schon vor dem Verbinden da waren. */
  protected readonly aeltere = computed((): Angabe => {
    const { bis, fertig, angehalten, gesehen, gesamt, dokumente } = this.postfach().aeltere;
    if (fertig) {
      return angabe('postfach.aeltere.fertig', { dokumente });
    }
    if (gesamt === undefined) {
      return angabe(angehalten ? 'postfach.aeltere.vorherAngehalten' : 'postfach.aeltere.beginnt');
    }
    // Was inzwischen gelöscht ist, zählt nur noch beim Gesehenen.
    const werte = {
      tag: this.texte.tag(bis),
      gesehen,
      gesamt: Math.max(gesamt, gesehen),
      dokumente,
    };
    return angabe(angehalten ? 'postfach.aeltere.angehalten' : 'postfach.aeltere.stand', werte);
  });

  protected oeffne(was: 'aendern' | 'trennen') {
    this.fehler.set(undefined);
    this.offen.update((bisher) => (bisher === was ? undefined : was));
  }

  protected rufeAb() {
    return this.versuche('postfach.abgerufen', () =>
      this.aenderung.sende('post', '/api/postfaecher/{id}/abruf', {
        pfad: { id: this.postfach().id },
      }),
    );
  }

  protected schalteAeltere() {
    const angehalten = !this.postfach().aeltere.angehalten;
    return this.versuche(
      angehalten ? 'postfach.aeltere.haeltAn' : 'postfach.aeltere.gehtWeiter',
      () =>
        this.aenderung.sende('put', '/api/postfaecher/{id}/aeltere', {
          pfad: { id: this.postfach().id },
          inhalt: { angehalten },
        }),
    );
  }

  protected trenne() {
    return this.versuche('postfach.getrennt', () =>
      this.aenderung.sende('delete', '/api/postfaecher/{id}', { pfad: { id: this.postfach().id } }),
    );
  }

  protected melde(text: Meldung) {
    this.offen.set(undefined);
    this.fertig.emit(angabe(text, { name: this.postfach().adresse }));
  }

  private async versuche(text: Meldung, vorgang: () => Promise<void>) {
    this.fehler.set(undefined);
    try {
      await vorgang();
      this.melde(text);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
