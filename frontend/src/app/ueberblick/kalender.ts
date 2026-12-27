import { Component, ElementRef, afterRenderEffect, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, type Params, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Symbolbild } from '../bausteine/symbol';
import { Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { type Frist, Fristenliste } from './fristenliste';
import { bewege, heute, monatVon, wochen } from './monat';

interface Garantieende {
  readonly tag: string;
  readonly name: string;
  readonly beleg: number;
}

/** Was in der Zelle eines Tages steht. */
interface Zeile {
  readonly art: Frist['art'] | 'GARANTIE';
  readonly text: string;
  readonly erledigt: boolean;
}

/** Mehr passt am PC nicht in eine Zelle. */
const ZEILEN = 3;

/**
 * Ein Monat mit allem, was in den Dokumenten einen Tag hat, und darunter dasselbe als Liste. Monat und Tag stehen in
 * der Adresse, damit „Zurück“ dorthin führt.
 */
@Component({
  selector: 'app-kalender',
  imports: [Fristenliste, Knopf, Personenwahl, RouterLink, Seite, Symbolbild],
  templateUrl: './kalender.html',
  styleUrl: './kalender.css',
})
export class Kalender {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly heute = heute();
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly monat = computed(() => monatVon(this.angaben().get('monat')));
  protected readonly wochen = computed(() => wochen(this.monat()));
  private readonly tage = computed(() =>
    this.wochen()
      .flat()
      .filter((tag) => tag !== null),
  );
  /** Fehlt, solange die Liste den ganzen Monat zeigt. */
  protected readonly tag = computed(() => {
    const tag = this.angaben().get('tag');
    return tag && this.tage().includes(tag) ? tag : undefined;
  });
  /** Nur ein Tag ist mit der Tabulatortaste erreichbar, zu den anderen führen die Pfeiltasten. */
  private readonly angesteuert = signal<string | undefined>(undefined);
  /** Bekommt den Fokus, sobald er zu sehen ist. */
  private readonly fokusziel = signal<string | undefined>(undefined);
  protected readonly erreichbar = computed(
    () =>
      [this.angesteuert(), this.tag(), this.heute].find(
        (tag) => tag && this.tage().includes(tag),
      ) ?? this.tage()[0],
  );
  /** Montag bis Sonntag. */
  protected readonly wochentage = computed(() =>
    ['05', '06', '07', '08', '09', '10', '11'].map((tag) => ({
      kurz: this.texte.wochentag(`2026-01-${tag}`, 'short'),
      lang: this.texte.wochentag(`2026-01-${tag}`, 'long'),
    })),
  );

  protected readonly fristen = lies('/api/kalender', () => ({
    suche: {
      von: this.tage()[0],
      bis: this.tage().at(-1)!,
      ...vorfilterMitFuerMich(this.wer()),
    },
  }));
  /** Braucht bei vielen Belegen länger, deshalb wartet der Kalender nicht darauf. */
  private readonly kaeufe = lies('/api/kaeufe', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));

  private readonly alleGarantien = computed((): Garantieende[] => {
    const enden = new Map<string, Garantieende>();
    for (const { name, beleg, garantie } of this.kaeufe.hasValue() ? this.kaeufe.value() : []) {
      // Was jemand selbst eingetragen hat, geht vor.
      const tage = garantie.eingetragenBis
        ? [garantie.eingetragenBis]
        : garantie.funde.map(({ bis }) => bis);
      for (const tag of tage) {
        if (tag) {
          enden.set(`${beleg.nummer} ${tag}`, { tag, name, beleg: beleg.nummer });
        }
      }
    }
    return [...enden.values()].sort((a, b) => a.tag.localeCompare(b.tag));
  });

  private readonly jeTag = computed(() => {
    const ergebnis = new Map<string, Zeile[]>();
    const lege = (tag: string, zeile: Zeile) =>
      ergebnis.set(tag, [...(ergebnis.get(tag) ?? []), zeile]);
    for (const { tag, art, dokument, uhrzeit, erledigt } of this.fristen.hasValue()
      ? this.fristen.value()
      : []) {
      const text = uhrzeit ? `${uhrzeit} ${dokument.titel}` : dokument.titel;
      lege(tag, { art, text, erledigt: !!erledigt });
    }
    for (const { tag, name } of this.alleGarantien()) {
      lege(tag, { art: 'GARANTIE', text: name, erledigt: false });
    }
    return ergebnis;
  });

  protected readonly gezeigteFristen = computed(() =>
    (this.fristen.hasValue() ? this.fristen.value() : []).filter(
      ({ tag }) => !this.tag() || tag === this.tag(),
    ),
  );
  protected readonly gezeigteGarantien = computed(() =>
    this.alleGarantien().filter(({ tag }) =>
      this.tag() ? tag === this.tag() : this.tage().includes(tag),
    ),
  );
  protected readonly stand = computed((): Angabe | undefined =>
    this.fristen.hasValue()
      ? angabe('kalender.stand', {
          anzahl: this.gezeigteFristen().length + this.gezeigteGarantien().length,
        })
      : this.fristen.isLoading()
        ? angabe('suche.wirdGeladen')
        : undefined,
  );
  protected readonly fehler = computed((): Angabe | undefined => {
    const fristen = this.fristen.error();
    const kaeufe = this.kaeufe.error();
    return fristen
      ? fehlertext(fristen)
      : kaeufe
        ? angabe('kalender.fehler.garantien', { grund: fehlertext(kaeufe) })
        : undefined;
  });

  constructor() {
    // Liegt der Tag in einem anderen Monat, gibt es seinen Knopf erst nach dem Wechsel.
    afterRenderEffect(() => {
      const ziel = this.fokusziel();
      if (ziel && this.tage().includes(ziel)) {
        this.element.nativeElement.querySelector<HTMLElement>(`[data-tag="${ziel}"]`)?.focus();
        this.fokusziel.set(undefined);
      }
    });
  }

  protected zelle(tag: string) {
    const alle = this.jeTag().get(tag) ?? [];
    const zeilen = alle.length > ZEILEN ? alle.slice(0, ZEILEN - 1) : alle;
    return { anzahl: alle.length, zeilen, weitere: alle.length - zeilen.length };
  }

  protected blaettere(monate: number) {
    const [jahr, monat] = this.monat().split('-').map(Number);
    const ziel = new Date(Date.UTC(jahr, monat - 1 + monate, 1)).toISOString().slice(0, 7);
    this.waehle({ monat: ziel, tag: null });
  }

  /** Noch einmal auf denselben Tag getippt, erscheint wieder der ganze Monat. */
  protected waehleTag(tag: string) {
    this.angesteuert.set(tag);
    this.waehle({ tag: tag === this.tag() ? null : tag, monat: this.monat() });
  }

  protected taste(ereignis: KeyboardEvent, tag: string) {
    const nachLinks = this.texte.sprache().richtung === 'rtl' ? 1 : -1;
    const ziel = bewege(ereignis.key, tag, nachLinks);
    if (!ziel || ereignis.ctrlKey || ereignis.altKey || ereignis.metaKey) {
      return;
    }
    ereignis.preventDefault();
    this.angesteuert.set(ziel);
    if (ziel.slice(0, 7) !== this.monat()) {
      this.waehle({ monat: ziel.slice(0, 7), tag: null });
    }
    this.fokusziel.set(ziel);
  }

  protected waehle(queryParams: Params) {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge' });
  }
}
