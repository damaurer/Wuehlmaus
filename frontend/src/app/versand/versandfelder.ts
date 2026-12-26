import { Component, computed, inject, input, model, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { Anhangsuche } from './anhangsuche';

type Versandangaben = components['schemas']['Versandangaben'];

/** Ein Dokument als Anhang, mit dem Namen, unter dem die Person es kennt. */
export interface Anhang {
  readonly dokument: number;
  /** Eine ausgefüllte Fassung. Fehlt beim Original. */
  readonly fassung?: string;
  readonly name: string;
}

/** Was in einem Formular mit `app-versandfelder` steht. */
export function versandangaben(
  werte: Record<string, string>,
  anhaenge: readonly Anhang[],
): Versandangaben {
  const fassungen = anhaenge.flatMap(({ fassung }) => fassung ?? []);
  return {
    postfach: werte['postfach'] || undefined,
    empfaenger: werte['empfaenger'],
    betreff: werte['betreff'],
    text: werte['text'],
    dokumente: anhaenge.filter(({ fassung }) => !fassung).map(({ dokument }) => dokument),
    ...(fassungen.length ? { fassungen } : {}),
  };
}

/** Die Felder einer E-Mail, für `app-formular`. */
@Component({
  selector: 'app-versandfelder',
  imports: [Anhangsuche, Eingabe, Knopf, RouterLink],
  template: `
    @if (festeAdresse()) {
      <p>
        {{ t('versand.von') }} <bdi>{{ festeAdresse() }}</bdi>
        <input type="hidden" name="postfach" [value]="postfach()" />
      </p>
    } @else {
      @if (postfaecher.error(); as fehler) {
        <p role="alert">{{ t(fehlertext(fehler)) }}</p>
      }
      @if (postfaecher.hasValue() && !erlaubte().length) {
        <p class="hinweis">{{ t('versand.keinPostfach') }}</p>
        <a routerLink="/quellen">{{ t('versand.zuQuellen') }}</a>
      }
      <label class="feld">
        {{ t('versand.absender') }}
        <select name="postfach" required>
          @if (!gewaehlt()) {
            <option value="">{{ t('versand.absender.waehlen') }}</option>
          }
          @for (eines of erlaubte(); track eines.id) {
            <option [value]="eines.id" [selected]="eines.id === gewaehlt()">
              {{ eines.adresse }}
            </option>
          }
        </select>
      </label>
    }
    <app-eingabe
      #empfaengerfeld
      [titel]="t('versand.empfaenger')"
      feld="empfaenger"
      [hoechstens]="254"
      [technisch]="true"
      [hilfe]="t('versand.empfaenger.hilfe')"
      [wert]="empfaenger()"
    />
    <app-eingabe
      [titel]="t('versand.betreff')"
      feld="betreff"
      [hoechstens]="200"
      [wert]="betreff()"
    />
    <label class="feld">
      {{ t('versand.text') }}
      <textarea
        name="text"
        rows="8"
        required
        maxlength="50000"
        dir="auto"
        [value]="text()"
        (input)="text.set($any($event.target).value)"
      ></textarea>
    </label>
    <div class="feld" role="group" [attr.aria-label]="t('versand.anhang')">
      <span>{{ t('versand.anhang') }}</span>
      @if (formular() || anhaenge().length) {
        <ul>
          @if (formular(); as fest) {
            <li>
              <bdi>{{ fest.name }}</bdi>
            </li>
          }
          @for (anhang of anhaenge(); track anhang) {
            <li>
              <bdi>{{ anhang.name }}</bdi>
              <button
                type="button"
                app-knopf
                [attr.aria-label]="t('versand.anhangEntfernen', { name: anhang.name })"
                (click)="entferne(anhang)"
              >
                {{ t('versand.entfernen') }}
              </button>
            </li>
          }
        </ul>
      } @else {
        <span class="neben">{{ t('versand.ohneAnhang') }}</span>
      }
    </div>
    <app-anhangsuche [vorhandene]="originale()" (gewaehlt)="haengeAn($event)" />
  `,
  styleUrl: './versandfelder.css',
})
export class Versandfelder {
  protected readonly t = inject(Texte).t;
  protected readonly fehlertext = fehlertext;

  readonly postfach = input('');
  readonly empfaenger = input('');
  readonly betreff = input('');
  readonly text = model('');
  /** Bei einer Antwort steht fest, von wo sie hinausgeht. Dann ist nichts zu wählen. */
  readonly festeAdresse = input('');
  /** Um dieses geht es in der E-Mail, es lässt sich nicht entfernen. */
  readonly formular = input<Anhang>();
  readonly anhaenge = model.required<readonly Anhang[]>();
  protected readonly originale = computed(() => this.anhaenge().filter(({ fassung }) => !fassung));
  private readonly empfaengerfeld = viewChild.required<Eingabe>('empfaengerfeld');

  protected readonly postfaecher = lies('/api/postfaecher', () =>
    this.festeAdresse() ? undefined : {},
  );
  protected readonly erlaubte = computed(() =>
    this.postfaecher.hasValue()
      ? this.postfaecher.value().postfaecher.filter(({ senden }) => senden)
      : [],
  );
  /** Gibt es nur eines, ist nichts zu wählen. */
  protected readonly gewaehlt = computed(() => {
    const erlaubte = this.erlaubte();
    return (
      erlaubte.find(({ id }) => id === this.postfach()) ??
      (erlaubte.length === 1 ? erlaubte[0] : undefined)
    )?.id;
  });

  nimmEmpfaenger(adresse: string) {
    this.empfaengerfeld().setze(adresse);
  }

  protected haengeAn(anhang: Anhang) {
    this.anhaenge.update((alle) => [...alle, anhang]);
  }

  protected entferne(anhang: Anhang) {
    this.anhaenge.update((alle) => alle.filter((einer) => einer !== anhang));
  }
}
