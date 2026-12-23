import { DOCUMENT, DestroyRef, inject } from '@angular/core';
import { lies } from '../api/api';

const TAKT = 5_000;
/** Wartet nichts, ändert sich nur etwas, wenn neue Dateien kommen. Dann genügt jeder vierte Takt. */
const TAKTE_IN_RUHE = 4;

/** Die Zähler des Einlesens, fortlaufend aktuell, solange die Ansicht offen und zu sehen ist. */
export function beobachteEinlesestand() {
  const dokument = inject(DOCUMENT);
  const stand = lies('/api/einlesen/stand');

  const frageNach = () => {
    // Antwortet ein langsames Gerät noch nicht, stauen sich keine Aufrufe.
    if (!dokument.hidden && !stand.isLoading()) {
      stand.reload();
    }
  };
  let takt = 0;
  const uhr = setInterval(() => {
    const inArbeit = stand.hasValue() && stand.value().wartend > 0;
    if (++takt % TAKTE_IN_RUHE === 0 || inArbeit) {
      frageNach();
    }
  }, TAKT);
  dokument.addEventListener('visibilitychange', frageNach);
  inject(DestroyRef).onDestroy(() => {
    clearInterval(uhr);
    dokument.removeEventListener('visibilitychange', frageNach);
  });
  return stand;
}
