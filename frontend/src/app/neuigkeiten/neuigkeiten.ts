import { Component, DOCUMENT, DestroyRef, computed, inject, output, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Symbolbild } from '../bausteine/symbol';
import { Texte } from '../sprache/texte';

/** So oft fragt die App nach, während sie offen ist. */
const MINUTEN = 15;

type Neuigkeit = components['schemas']['Neuigkeit'];

/**
 * Was seit dem letzten Besuch dazukam, je Bereich eine Zeile. Gefragt wird beim Öffnen der App, bei jeder
 * Rückkehr zu ihr und ab und zu, solange sie offen ist. Eine Zeile bleibt, bis die Person sie antippt oder schließt.
 */
@Component({
  selector: 'app-neuigkeiten',
  imports: [Knopf, RouterLink, Symbolbild],
  template: `
    @if (offene().length) {
      <ul [attr.aria-label]="t('neuigkeit.titel')">
        @for (neuigkeit of offene(); track neuigkeit.art) {
          <li>
            <a [routerLink]="router.parseUrl(neuigkeit.adresse)" (click)="erledige(neuigkeit)">{{
              t(neuigkeit.text)
            }}</a>
            <button
              type="button"
              app-knopf
              [attr.aria-label]="t('neuigkeit.schliessen', { text: t(neuigkeit.text) })"
              (click)="erledige(neuigkeit)"
            >
              <app-symbol name="schliessen" />
            </button>
          </li>
        }
      </ul>
    }
  `,
  styleUrl: './neuigkeiten.css',
})
export class Neuigkeiten {
  protected readonly t = inject(Texte).t;
  protected readonly router = inject(Router);
  private readonly aenderung = inject(Aenderung);
  private readonly anmeldung = inject(Anmeldung);

  /** Eine Zeile ist verschwunden, und mit ihr der Fokus. */
  readonly erledigt = output<void>();

  private readonly stand = lies('/api/neuigkeiten', () =>
    this.anmeldung.schritt() === 'fertig' ? {} : undefined,
  );
  /** Bis das Backend es weiß, stünde es nach einer Rückkehr sonst noch einmal da. */
  private readonly gesehen = signal<ReadonlySet<string>>(new Set());
  protected readonly offene = computed(() =>
    this.stand.hasValue() ? this.stand.value().filter((n) => !this.gesehen().has(marke(n))) : [],
  );

  constructor() {
    const dokument = inject(DOCUMENT);
    const frageNach = () => {
      if (!dokument.hidden && !this.stand.isLoading()) {
        this.stand.reload();
      }
    };
    dokument.addEventListener('visibilitychange', frageNach);
    // Bleibt die App über Nacht offen, erscheint morgens trotzdem, was heute ansteht.
    const wecker = setInterval(frageNach, MINUTEN * 60_000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(wecker);
      dokument.removeEventListener('visibilitychange', frageNach);
    });
  }

  protected erledige(neuigkeit: Neuigkeit) {
    this.gesehen.update((vorher) => new Set(vorher).add(marke(neuigkeit)));
    this.erledigt.emit();
    const { art, bis } = neuigkeit;
    // Scheitert es, etwa ohne Heimnetz, erscheint die Zeile beim nächsten Öffnen wieder.
    this.aenderung
      .sende('post', '/api/neuigkeiten/gesehen', { inhalt: [{ art, bis }] })
      .catch((fehler) => console.error(fehler));
  }
}

const marke = ({ art, bis }: Neuigkeit) => `${art} ${bis}`;
