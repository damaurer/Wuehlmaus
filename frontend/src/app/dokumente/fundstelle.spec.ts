import { auszug, markenAuf, zerlege } from './fundstelle';

describe('Fundstellen', () => {
  const kurz = (text: string, marken: Parameters<typeof zerlege>[1]) =>
    zerlege(text, marken).map((teil) => [teil.text, teil.art]);

  it('zerlegen den Text, einzelne Wörter gehen vor', () => {
    const marken = [
      { anfang: 9, ende: 13 },
      { anfang: 4, ende: 18, ganz: true },
    ];
    expect(kurz('Die Post kam am Montag', marken)).toEqual([
      ['Die ', undefined],
      ['Post ', 'ganz'],
      ['kam ', 'wort'],
      ['am Mo', 'ganz'],
      ['ntag', undefined],
    ]);
    expect(kurz('Miete', [])).toEqual([['Miete', undefined]]);
    expect(kurz('', [])).toEqual([]);
  });

  it('gelten ohne Wort der Frage ganz und nur auf ihrer Seite', () => {
    const stellen = [
      { seite: 2, anfang: 5, ende: 40, marken: [] },
      { seite: 2, anfang: 50, ende: 90, marken: [{ anfang: 60, ende: 65 }] },
      { seite: 3, anfang: 0, ende: 9, marken: [] },
    ];
    expect(markenAuf(2, stellen)).toEqual([
      { anfang: 5, ende: 40, ganz: true },
      { anfang: 60, ende: 65 },
    ]);
  });

  it('stehen im Auszug an der richtigen Stelle, mit ganzen Wörtern am Rand', () => {
    const text = `${'Wort '.repeat(50)}Kaution ${'Ende '.repeat(80)}`;
    const { text: stueck, marken } = auszug(text, [{ anfang: 250, ende: 257 }]);

    expect(stueck.slice(marken[0].anfang, marken[0].ende)).toBe('Kaution');
    expect(stueck).toMatch(/^… Wort .* Ende …$/);
    expect(auszug('Kurzer Text', [])).toEqual({ text: 'Kurzer Text', marken: [] });
    expect(auszug('x'.repeat(1000), [{ anfang: 500, ende: 510 }]).text).toMatch(/^… x+ …$/);
  });
});
