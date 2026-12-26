import { stelleFrei } from './unterschrift-bild';

/** Ein Blatt, das nach rechts dunkler wird, mit einem blauen Strich und einem Staubkorn. */
function foto(strich: boolean) {
  const [width, height] = [300, 120];
  const data = new Uint8ClampedArray(width * height * 4);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const papier = 245 - x * 0.35;
      const schrift = strich && y >= 50 && y < 56 && x >= 60 && x < 240;
      const staub = x === 10 && y === 10;
      data.set(
        schrift ? [30, 40, 110, 255] : staub ? [0, 0, 0, 255] : [papier, papier, papier, 255],
        4 * (y * width + x),
      );
    }
  }
  return { data, width, height } as ImageData;
}

describe('stelleFrei', () => {
  it('lässt nur die Schrift übrig, auch auf ungleich hellem Papier', () => {
    const bild = foto(true);
    expect(stelleFrei(bild)).toEqual({ links: 60, oben: 50, breite: 180, hoehe: 6 });
    const punkt = (x: number, y: number) => [
      ...bild.data.slice(4 * (y * 300 + x), 4 * (y * 300 + x) + 4),
    ];
    expect(punkt(150, 53)).toEqual([30, 40, 110, 255]);
    expect(punkt(280, 100)[3]).toBe(0);
    expect(punkt(10, 10)[3]).toBe(0);
  });

  it('findet auf leerem Papier nichts', () => {
    expect(stelleFrei(foto(false))).toBeUndefined();
  });
});
