import { Component, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { type Postfach, PostfachFormular } from './postfach-formular';

/** Was es unter „Quellen“ zu einem eigenen Postfach zu tun gibt. */
@Component({
  selector: 'app-postfach-abschnitt',
  imports: [Knopf, PostfachFormular, RouterLink],
  template: `
    @if (postfach().laeuft) {
      <p class="neben">{{ t('postfach.laeuft') }}</p>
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
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly postfach = input.required<Postfach>();
  readonly aktiv = input.required<boolean>();
  /** Etwas ist geändert, und die Seite soll es sagen. */
  readonly fertig = output<Angabe>();

  protected readonly offen = signal<'aendern' | 'trennen' | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);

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

  protected trenne() {
    return this.versuche('postfach.getrennt', () =>
      this.aenderung.sende('delete', '/api/postfaecher/{id}', { pfad: { id: this.postfach().id } }),
    );
  }

  protected melde(text: 'postfach.geaendert' | 'postfach.abgerufen' | 'postfach.getrennt') {
    this.offen.set(undefined);
    this.fertig.emit(angabe(text, { name: this.postfach().adresse }));
  }

  private async versuche(
    text: 'postfach.abgerufen' | 'postfach.getrennt',
    vorgang: () => Promise<void>,
  ) {
    this.fehler.set(undefined);
    try {
      await vorgang();
      this.melde(text);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
