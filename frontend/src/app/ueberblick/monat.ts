/** Rechnen mit Tagen wie „2026-12-27“. In UTC, denn dort hat jeder Tag 24 Stunden. */

const text = (datum: Date) => datum.toISOString().slice(0, 10);

function verschiebe(tag: string, tage: number) {
  const datum = new Date(`${tag}T00:00:00Z`);
  datum.setUTCDate(datum.getUTCDate() + tage);
  return text(datum);
}

/** Der heutige Tag an diesem Gerät. */
export function heute(jetzt = new Date()) {
  return text(new Date(Date.UTC(jetzt.getFullYear(), jetzt.getMonth(), jetzt.getDate())));
}

/** Ein Monat wie „2026-12“, sonst der laufende. */
export function monatVon(wunsch: string | null) {
  return wunsch && /^(19|20|21)\d\d-(0[1-9]|1[0-2])$/.test(wunsch) ? wunsch : heute().slice(0, 7);
}

/** Die Tage eines Monats in Wochen ab Montag. Davor und danach bleiben Plätze leer. */
export function wochen(monat: string): (string | null)[][] {
  const erster = `${monat}-01`;
  const davor = (new Date(`${erster}T00:00:00Z`).getUTCDay() + 6) % 7;
  const plaetze: (string | null)[] = Array(davor).fill(null);
  for (let tag = erster; tag.startsWith(monat); tag = verschiebe(tag, 1)) {
    plaetze.push(tag);
  }
  while (plaetze.length % 7) {
    plaetze.push(null);
  }
  return Array.from({ length: plaetze.length / 7 }, (_, w) => plaetze.slice(w * 7, w * 7 + 7));
}

/**
 * Wohin eine Taste führt. Bei anderen Tasten nichts.
 *
 * @param nachLinks so viele Tage weiter geht es mit der Pfeiltaste nach links, je nach Leserichtung
 */
export function bewege(taste: string, tag: string, nachLinks: 1 | -1): string | undefined {
  switch (taste) {
    case 'ArrowLeft':
      return verschiebe(tag, nachLinks);
    case 'ArrowRight':
      return verschiebe(tag, -nachLinks);
    case 'ArrowUp':
      return verschiebe(tag, -7);
    case 'ArrowDown':
      return verschiebe(tag, 7);
    default:
      return undefined;
  }
}
