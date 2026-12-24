import type { Karte } from './antwortstrom';
import { zerlegeAntwort } from './antworttext';

describe('zerlegeAntwort', () => {
  const karte = { nr: 2, seite: 1, quelle: true } as Karte;

  it('findet Verweise und unbelegte Angaben und verliert keinen Text', () => {
    const text = 'Es sind 471 EUR [2], nicht 12 [3].';
    expect(zerlegeAntwort(text, [karte], [{ anfang: 8, ende: 11 }])).toEqual([
      { text: 'Es sind ' },
      { text: '471', unbelegt: true },
      { text: ' EUR ' },
      { text: '2', quelle: karte },
      { text: ', nicht 12 [3].' },
    ]);
  });

  it('kommt mit leerem Text zurecht', () => {
    expect(zerlegeAntwort('', [], [])).toEqual([]);
  });
});
