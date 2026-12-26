import { breiter, groesser, verschiebe } from './formular-lage';

describe('Lage eines Felds', () => {
  it('bleibt beim Verschieben gleich groß und auf der Seite', () => {
    expect(verschiebe([1000, 2000, 3000, 2200], 50.4, -100)).toEqual([1050, 1900, 3050, 2100]);
    expect(verschiebe([1000, 2000, 3000, 2200], -5000, 9000)).toEqual([0, 9800, 2000, 10000]);
  });

  it('wird nach rechts breiter und nie zu schmal', () => {
    expect(breiter([1000, 0, 3000, 200], 200)).toEqual([1000, 0, 3200, 200]);
    expect(breiter([1000, 0, 9900, 200], 200)).toEqual([1000, 0, 10000, 200]);
    expect(breiter([1000, 0, 1300, 200], -200)).toEqual([1000, 0, 1200, 200]);
    // Ein kleines Kästchen zum Ankreuzen wächst nicht, wenn es schmaler werden soll.
    expect(breiter([1000, 0, 1150, 200], -200)).toEqual([1000, 0, 1150, 200]);
  });

  it('wächst im selben Verhältnis und bleibt links unten liegen', () => {
    expect(groesser([1000, 1000, 3000, 1500], 400)).toEqual([1000, 900, 3400, 1500]);
    // Oben ist die Seite zu Ende.
    expect(groesser([1000, 0, 3000, 500], 400)).toEqual([1000, 0, 3000, 500]);
  });
});
