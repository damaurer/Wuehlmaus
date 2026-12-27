import { Component, type ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { BeschraenkungFormular } from './beschraenkung-formular';
import { ordnerpfad } from './einordnung';

/** Wer welchen Ordner sieht. Gezeigt werden nur Ordner, von denen die Person wissen darf. */
@Component({
  selector: 'app-ordnerzugriff',
  imports: [BeschraenkungFormular, Knopf, RouterLink, Seite],
  template: `
    <app-seite [titel]="t('beschraenkung.ordnerliste')">
      <a aktionen app-knopf routerLink="/dokumente">{{ t('verlauf.zuDenDokumenten') }}</a>
      <p>{{ t('beschraenkung.erklaerung') }}</p>
      <p #status role="status" tabindex="-1" [class.meldung]="meldung()">{{ t(stand()) }}</p>
      @if (ordner.error(); as fehler) {
        <p role="alert">{{ t(fehlertext(fehler)) }}</p>
      }
      @if (ordner.hasValue() && ordner.value().length) {
        <ul>
          @for (eine of ordner.value(); track eine.id) {
            @let name = ordnerpfad(eine.pfad, t);
            <li>
              <h2>
                <bdi>{{ name }}</bdi>
              </h2>
              <p>
                {{
                  eine.alle
                    ? t('beschraenkung.alleSehen')
                    : t('beschraenkung.nurSehen', { namen: aufzaehlung(eine.sehen) })
                }}
              </p>
              <p class="neben">{{ t('beschraenkung.anzahl', { anzahl: eine.dokumente }) }}</p>
              <button
                type="button"
                app-knopf
                [attr.aria-label]="t('beschraenkung.aendernVon', { ordner: name })"
                [attr.aria-expanded]="offen() === eine.id"
                (click)="oeffne(eine.id)"
              >
                {{ t('beschraenkung.aendern') }}
              </button>
              @if (offen() === eine.id) {
                <app-beschraenkung-formular
                  [ziel]="{ ordner: eine.id }"
                  [regel]="eine.regel"
                  (gespeichert)="ladeNeu(gespeichert)"
                  (veraltet)="ladeNeu($event)"
                />
              }
            </li>
          }
        </ul>
      }
    </app-seite>
  `,
  styles: `
    ul {
      width: 100%;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    li {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 6px;
      padding: 14px 0;
      border-top: 1px solid var(--farbe-linie);
      overflow-wrap: anywhere;
    }
    h2 {
      font-size: 1.0625rem;
    }
    .neben {
      color: var(--farbe-nebentext);
      font-size: 0.9375rem;
    }
    [role='status']:empty {
      display: none;
    }
    [role='status']:focus {
      outline: none;
    }
    .meldung {
      padding: 10px 12px;
      color: var(--farbe-haupt);
      background: var(--farbe-auswahl);
      border-radius: var(--rundung);
    }
  `,
})
export class Ordnerzugriff {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly aufzaehlung = this.texte.aufzaehlung;
  protected readonly fehlertext = fehlertext;
  protected readonly ordnerpfad = ordnerpfad;
  protected readonly gespeichert = angabe('beschraenkung.gespeichert');

  protected readonly ordner = lies('/api/ordner');
  /** Id des Ordners, dessen Formular offen ist. */
  protected readonly offen = signal('');
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');

  protected readonly stand = computed(() => {
    if (this.meldung() || this.ordner.error()) {
      return this.meldung();
    }
    if (!this.ordner.hasValue()) {
      return angabe('suche.wirdGeladen');
    }
    return this.ordner.value().length ? undefined : angabe('beschraenkung.keineOrdner');
  });

  protected oeffne(id: string) {
    this.meldung.set(undefined);
    this.offen.update((bisher) => (bisher === id ? '' : id));
  }

  protected ladeNeu(meldung: Angabe) {
    this.offen.set('');
    this.meldung.set(meldung);
    this.ordner.reload();
    // Leer ist sie ausgeblendet und nimmt keinen Fokus an, der angetippte Knopf verschwindet.
    setTimeout(() => this.status().nativeElement.focus());
  }
}
