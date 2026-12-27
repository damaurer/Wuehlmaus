import { DOCUMENT, Injectable, computed, inject } from '@angular/core';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';

const TAKT = 60_000;

/** Wie viele Vorschläge offen sind, um die sich die Person kümmert, für den Zähler im Menü. */
@Injectable({ providedIn: 'root' })
export class OffeneVorschlaege {
  private readonly dokument = inject(DOCUMENT);
  private readonly anmeldung = inject(Anmeldung);

  private readonly stand = lies('/api/vorschlaege/anzahl', () =>
    this.anmeldung.schritt() === 'fertig' ? {} : undefined,
  );
  readonly anzahl = computed(() => (this.stand.hasValue() ? this.stand.value().offen : 0));

  constructor() {
    const frageNach = () => {
      if (!this.dokument.hidden) {
        this.ladeNeu();
      }
    };
    setInterval(frageNach, TAKT);
    this.dokument.addEventListener('visibilitychange', frageNach);
  }

  /** Nach jeder Entscheidung, damit der Zähler nicht hinterherhinkt. */
  ladeNeu() {
    if (!this.stand.isLoading()) {
      this.stand.reload();
    }
  }
}
