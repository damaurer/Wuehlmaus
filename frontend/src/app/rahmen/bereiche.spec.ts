import { BEREICHE, menueAus, routenAus } from './bereiche';

describe('Bereiche', () => {
  const alle = BEREICHE.map((bereich) => ({ ...bereich, laden: async () => class {} }));
  const namen = (bereiche: readonly { name: string }[]) => bereiche.map((b) => b.name);

  it('stehen am PC im Menü und am Handy in der Leiste', () => {
    const menue = menueAus(alle);

    expect(namen(menue.seite)).toEqual([
      'Assistent',
      'Dokumente',
      'Eingang',
      'Überblick',
      'Ablageorte',
      'Quellen',
      'Einstellungen',
    ]);
    expect(namen(menue.leiste)).toEqual([
      'Assistent',
      'Dokumente',
      'Erfassen',
      'Eingang',
      'Überblick',
    ]);
    expect(namen(menue.weitere)).toEqual(['Ablageorte', 'Quellen', 'Einstellungen']);
  });

  it('haben ohne Inhalt weder Menüpunkt noch Adresse', () => {
    const leer = BEREICHE.map((bereich) => ({ ...bereich, laden: undefined }));

    expect(menueAus(leer)).toEqual({ seite: [], leiste: [], weitere: [] });
    expect(routenAus(leer)).toEqual([]);
  });
});
