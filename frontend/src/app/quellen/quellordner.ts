import { Component, computed, inject, signal } from '@angular/core';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Wählt für `app-formular` einen der eingehängten Ordner. Ausgewählt ist immer der, der gerade offen ist. */
@Component({
  selector: 'app-quellordner',
  imports: [Knopf],
  template: `
    <p class="titel">{{ t('quellen.ordner') }}</p>
    <input type="hidden" name="pfad" [value]="pfad()" />
    @if (wahl.error(); as fehler) {
      <p class="hinweis" role="alert">{{ t(fehlertext(fehler)) }}</p>
    }
    @if (wahl.hasValue() && !wahl.value().eingestellt) {
      <p class="hinweis">{{ t('quellen.ordner.nichtEingestellt') }}</p>
    } @else {
      <p role="status">
        {{ t('quellen.ordner.gewaehlt', { ordner: pfad() || t('quellen.ordner.oben') }) }}
      </p>
      @if (pfad()) {
        <button type="button" app-knopf (click)="hinauf()">
          {{ t('quellen.ordner.hinauf') }}
        </button>
      }
      @if (wahl.hasValue()) {
        <ul [attr.aria-label]="t('quellen.ordner')">
          @for (ordner of wahl.value().unterordner; track ordner.pfad) {
            <li>
              <button type="button" (click)="pfad.set(ordner.pfad)">
                <bdi>{{ ordner.name }}</bdi>
              </button>
            </li>
          } @empty {
            <li class="neben">{{ t('quellen.ordner.keine') }}</li>
          }
        </ul>
      }
    }
  `,
  styleUrl: './quellordner.css',
})
export class Quellordner {
  protected readonly t = inject(Texte).t;
  protected readonly fehlertext = fehlertext;

  protected readonly pfad = signal('');
  private readonly suche = computed(() => ({ suche: { pfad: this.pfad() } }));
  protected readonly wahl = lies('/api/quellen/ordner', this.suche);

  protected hinauf() {
    this.pfad.update((pfad) => pfad.slice(0, Math.max(0, pfad.lastIndexOf('/'))));
  }
}
