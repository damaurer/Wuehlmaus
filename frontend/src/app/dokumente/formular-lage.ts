/** Links, oben, rechts, unten in Zehntausendsteln der Seite, in jeder Sprache von links gemessen. */
export type Lage = readonly number[];

const GANZ = 10_000;

/** Schmaler lässt es sich nicht mehr anfassen. Das Backend prüft es auch. */
const BREITE_MINDESTENS = 200;

/** Gleich groß und immer ganz auf der Seite. */
export function verschiebe([links, oben, rechts, unten]: Lage, x: number, y: number): Lage {
  const dx = Math.round(Math.min(Math.max(x, -links), GANZ - rechts));
  const dy = Math.round(Math.min(Math.max(y, -oben), GANZ - unten));
  return [links + dx, oben + dy, rechts + dx, unten + dy];
}

/** Ändert Breite und Höhe im selben Verhältnis. Links unten bleibt es liegen, wie eine Unterschrift auf ihrer Linie. */
export function groesser(lage: Lage, um: number): Lage {
  const [links, oben, rechts, unten] = lage;
  const neu = breiter(lage, um)[2];
  const hoehe = Math.round(((unten - oben) * (neu - links)) / (rechts - links));
  return hoehe > unten ? lage : [links, unten - hoehe, neu, unten];
}

/** Ändert nur die rechte Kante, denn links beginnt der Text. */
export function breiter([links, oben, rechts, unten]: Lage, um: number): Lage {
  const neu = Math.min(GANZ, Math.max(links + BREITE_MINDESTENS, rechts + um));
  return neu > rechts === um > 0 ? [links, oben, neu, unten] : [links, oben, rechts, unten];
}
