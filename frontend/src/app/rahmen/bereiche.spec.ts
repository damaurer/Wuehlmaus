import { BEREICHE, menueAus, routenAus } from './bereiche';

describe('Bereiche', () => {
  const alle = BEREICHE.map((bereich) => ({ ...bereich, laden: async () => class {} }));
  const namen = (bereiche: readonly { name: string }[]) => bereiche.map((b) => b.name);

  it('stehen am PC im Menü und am Handy in der Leiste', () => {
    const menue = menueAus(alle);

    expect(namen(menue.seite)).toEqual([
      'bereich.assistent',
      'bereich.dokumente',
      'bereich.eingang',
      'bereich.ueberblick',
      'bereich.ablageorte',
      'bereich.quellen',
      'bereich.einstellungen',
    ]);
    expect(namen(menue.leiste)).toEqual([
      'bereich.assistent',
      'bereich.dokumente',
      'bereich.erfassen',
      'bereich.eingang',
      'bereich.ueberblick',
    ]);
    expect(namen(menue.weitere)).toEqual([
      'bereich.ablageorte',
      'bereich.quellen',
      'bereich.einstellungen',
    ]);
  });

  it('haben ohne Inhalt weder Menüpunkt noch Adresse', () => {
    const leer = BEREICHE.map((bereich) => ({ ...bereich, laden: undefined }));

    expect(menueAus(leer)).toEqual({ seite: [], leiste: [], weitere: [] });
    expect(routenAus(leer)).toEqual([]);
  });
});
