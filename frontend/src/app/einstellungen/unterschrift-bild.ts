/** Von 0 bis 1. Was kaum dunkler ist als das Papier ringsum, ist Schatten oder Rauschen. */
const DUNKLER_AB = 0.14;

/** Ab hier deckt die Schrift ganz. */
const DUNKLER_VOLL = 0.36;

/** Kantenlänge der Felder, in denen die Helligkeit des Papiers gemessen wird. Größer als jeder Strich breit ist. */
const FELD = 48;

/** So viele zusammenhängende Punkte sind mindestens ein Strich und kein Staub. */
const PUNKTE_MINDESTENS = 30;

const SICHTBAR = 24;

export interface Rechteck {
  links: number;
  oben: number;
  breite: number;
  hoehe: number;
}

/**
 * Macht aus einem Foto einer Unterschrift die Schrift allein: Das Papier wird durchsichtig, auch wenn es ungleich
 * beleuchtet ist. Verändert die Punkte an Ort und Stelle.
 *
 * @returns wo Schrift ist, oder nichts, wenn keine zu finden war
 */
export function stelleFrei({ data, width, height }: ImageData): Rechteck | undefined {
  const helligkeit = new Float32Array(width * height);
  for (let i = 0; i < helligkeit.length; i++) {
    helligkeit[i] = (0.299 * data[4 * i] + 0.587 * data[4 * i + 1] + 0.114 * data[4 * i + 2]) / 255;
  }
  const papier = papierhelligkeit(helligkeit, width, height);
  const farbe = [0, 0, 0];
  let gewicht = 0;
  const deckung = new Uint8ClampedArray(helligkeit.length);
  for (let i = 0; i < helligkeit.length; i++) {
    const hier = papier(i % width, Math.floor(i / width));
    const dunkler = (hier - helligkeit[i]) / Math.max(hier, 0.2);
    const anteil = Math.min(1, Math.max(0, (dunkler - DUNKLER_AB) / (DUNKLER_VOLL - DUNKLER_AB)));
    deckung[i] = Math.round(anteil * 255);
    if (anteil === 1) {
      gewicht++;
      farbe.forEach((_, kanal) => (farbe[kanal] += data[4 * i + kanal]));
    }
  }
  entferneStaub(deckung, width, height);
  for (let i = 0; i < deckung.length; i++) {
    // Eine Farbe für alles, sonst blieben am Rand der Striche helle Reste vom Papier.
    farbe.forEach((summe, kanal) => (data[4 * i + kanal] = gewicht ? summe / gewicht : 0));
    data[4 * i + 3] = deckung[i];
  }
  return rand(deckung, width, height);
}

/** Je Feld ein heller Wert, dazwischen gleitend. */
function papierhelligkeit(helligkeit: Float32Array, breite: number, hoehe: number) {
  const spalten = Math.ceil(breite / FELD);
  const zeilen = Math.ceil(hoehe / FELD);
  const felder = Array.from({ length: spalten * zeilen }, (_, nr) => {
    const werte: number[] = [];
    const links = (nr % spalten) * FELD;
    const oben = Math.floor(nr / spalten) * FELD;
    for (let y = oben; y < Math.min(hoehe, oben + FELD); y += 2) {
      for (let x = links; x < Math.min(breite, links + FELD); x += 2) {
        werte.push(helligkeit[y * breite + x]);
      }
    }
    return werte.sort((a, b) => a - b)[Math.floor(werte.length * 0.85)];
  });
  const feld = (spalte: number, zeile: number) =>
    felder[
      Math.min(zeilen - 1, Math.max(0, zeile)) * spalten +
        Math.min(spalten - 1, Math.max(0, spalte))
    ];
  return (x: number, y: number) => {
    const u = (x + 0.5) / FELD - 0.5;
    const v = (y + 0.5) / FELD - 0.5;
    const spalte = Math.floor(u);
    const zeile = Math.floor(v);
    const oben = mische(feld(spalte, zeile), feld(spalte + 1, zeile), u - spalte);
    const unten = mische(feld(spalte, zeile + 1), feld(spalte + 1, zeile + 1), u - spalte);
    return mische(oben, unten, v - zeile);
  };
}

function mische(a: number, b: number, anteil: number) {
  return a + (b - a) * anteil;
}

function entferneStaub(deckung: Uint8ClampedArray, breite: number, hoehe: number) {
  const gesehen = new Uint8Array(deckung.length);
  for (let anfang = 0; anfang < deckung.length; anfang++) {
    if (gesehen[anfang] || deckung[anfang] < SICHTBAR) {
      continue;
    }
    const teil = [anfang];
    gesehen[anfang] = 1;
    for (let i = 0; i < teil.length; i++) {
      const x = teil[i] % breite;
      const y = Math.floor(teil[i] / breite);
      for (let ny = Math.max(0, y - 1); ny <= Math.min(hoehe - 1, y + 1); ny++) {
        for (let nx = Math.max(0, x - 1); nx <= Math.min(breite - 1, x + 1); nx++) {
          const n = ny * breite + nx;
          if (!gesehen[n] && deckung[n] >= SICHTBAR) {
            gesehen[n] = 1;
            teil.push(n);
          }
        }
      }
    }
    if (teil.length < PUNKTE_MINDESTENS) {
      teil.forEach((i) => (deckung[i] = 0));
    }
  }
}

function rand(deckung: Uint8ClampedArray, breite: number, hoehe: number): Rechteck | undefined {
  let [links, oben, rechts, unten] = [breite, hoehe, -1, -1];
  deckung.forEach((wert, i) => {
    if (wert >= SICHTBAR) {
      const x = i % breite;
      const y = Math.floor(i / breite);
      links = Math.min(links, x);
      rechts = Math.max(rechts, x);
      oben = Math.min(oben, y);
      unten = Math.max(unten, y);
    }
  });
  return rechts < 0
    ? undefined
    : { links, oben, breite: rechts - links + 1, hoehe: unten - oben + 1 };
}
