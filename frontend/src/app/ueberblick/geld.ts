import type { Texte } from '../sprache/texte';

/** Ein Betrag vom Konto. Was die Bank als Währung schreibt, muss keine sein. */
export function geld(
  texte: Texte,
  betrag: number,
  waehrung: string,
  signDisplay: 'auto' | 'exceptZero' = 'auto',
) {
  return /^[A-Z]{3}$/.test(waehrung)
    ? texte.zahl(betrag, { style: 'currency', currency: waehrung, signDisplay })
    : `${texte.zahl(betrag, { minimumFractionDigits: 2, signDisplay })} ${waehrung}`.trim();
}
