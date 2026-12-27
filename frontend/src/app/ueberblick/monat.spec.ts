import { bewege, heute, monatVon, wochen } from './monat';

describe('Monat', () => {
  it('beginnt jede Woche am Montag und lässt fremde Tage leer', () => {
    const dezember = wochen('2026-12');
    expect(dezember).toHaveLength(5);
    expect(dezember[0]).toEqual([null, ...[1, 2, 3, 4, 5, 6].map((t) => `2026-12-0${t}`)]);
    expect(dezember[4].slice(3)).toEqual(['2026-12-31', null, null, null]);
    // Fängt an einem Montag an und hat genau vier Wochen.
    expect(wochen('2027-02').map((woche) => woche.length)).toEqual([7, 7, 7, 7]);
    expect(wochen('2028-02').flat()).toContain('2028-02-29');
  });

  it('nimmt bei unbrauchbarer Angabe den laufenden Monat', () => {
    expect(monatVon('2026-12')).toBe('2026-12');
    expect(monatVon('2026-13')).toBe(heute().slice(0, 7));
    expect(monatVon(null)).toBe(heute().slice(0, 7));
  });

  it('führt mit den Pfeiltasten auch über das Ende des Monats', () => {
    expect(bewege('ArrowRight', '2026-12-31', -1)).toBe('2027-01-01');
    expect(bewege('ArrowRight', '2026-12-31', 1)).toBe('2026-12-30');
    expect(bewege('ArrowUp', '2027-01-01', -1)).toBe('2026-12-25');
    expect(bewege('Enter', '2027-01-01', -1)).toBeUndefined();
  });
});
