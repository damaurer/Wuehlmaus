import { Component, type ElementRef, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { Hochladen } from './hochladen';

/** So viele Namen stehen einzeln da. */
const NAMEN_HOECHSTENS = 100;

/** Wie weit das Hochladen ist und was daraus wurde. Leer, solange es nichts zu sagen gibt. */
@Component({
  selector: 'app-hochladestand',
  imports: [Knopf, RouterLink],
  templateUrl: './hochladestand.html',
  styleUrl: './hochladestand.css',
})
export class Hochladestand {
  protected readonly t = inject(Texte).t;
  protected readonly hochladen = inject(Hochladen);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');

  /** Je Grund die Dateien, damit derselbe Satz nicht hundertmal dasteht. */
  protected readonly probleme = computed(() => {
    const jeGrund = new Map<string, string[]>();
    for (const { name, grund } of this.hochladen.probleme().slice(0, NAMEN_HOECHSTENS)) {
      const text = this.t(grund);
      jeGrund.set(text, [...(jeGrund.get(text) ?? []), name]);
    }
    return [...jeGrund].map(([grund, namen]) => ({ grund, namen }));
  });
  protected readonly weitere = computed(
    () =>
      this.hochladen.anzahlProbleme() -
      Math.min(this.hochladen.probleme().length, NAMEN_HOECHSTENS),
  );

  protected brichAb() {
    this.hochladen.brichAb();
    this.springeZurMeldung();
  }

  protected schliesse() {
    this.hochladen.schliesse();
    this.springeZurMeldung();
  }

  /** Der angetippte Knopf verschwindet gleich. */
  private springeZurMeldung() {
    this.meldung().nativeElement.focus();
  }
}
