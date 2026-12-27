import { TestBed } from '@angular/core/testing';
import { PROBESPRACHEN } from '../../sprachen/probesprachen';
import { DEUTSCH, type Schluessel, type Sprache, type Uebersetzung } from '../../sprachen/sprachen';
import { KiHinweis } from './ki-hinweis';
import { Texte, angabe, finde } from './texte';

const sprache = (code: string, texte: object = {}, richtung?: 'rtl'): Sprache => ({
  code,
  name: code,
  richtung,
  laden: async () => ({ default: texte as Uebersetzung }),
});

describe('Texte', () => {
  let texte: Texte;
  const starte = (...sprachen: Sprache[]) => {
    texte = TestBed.inject(Texte);
    texte.angebot.set([DEUTSCH, ...sprachen]);
  };
  afterEach(() => texte.wechsle('de'));

  it('erscheinen auf Deutsch, wo eine Übersetzung fehlt oder unbrauchbar ist', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    starte(sprache('en', { 'allgemein.speichern': 'Save', 'allgemein.neuere': 'Newer {fehlt}' }), {
      ...sprache('fr'),
      laden: () => Promise.reject(new Error('offline')),
    });
    await texte.wechsle('en');
    expect(texte.t('allgemein.speichern')).toBe('Save');
    expect(texte.t('allgemein.aeltere')).toBe('Ältere');
    expect(texte.t('allgemein.neuere')).toBe('Neuere');
    expect(texte.t(undefined)).toBe('');
    expect(texte.t({ schluessel: 'gibt.es.nicht' })).toBe('gibt.es.nicht');

    await texte.wechsle('fr');
    expect(texte.sprache()).toBe(DEUTSCH);
    await texte.wechsle('nl', 'en-GB');
    expect(texte.sprache().code).toBe('en');
    await texte.wechsle('nl');
    expect(document.documentElement.lang).toBe(texte.sprache().code);
    vi.restoreAllMocks();
  });

  it('beugen nach den Regeln der Sprache, auch in Angaben aus dem Backend', async () => {
    const faelle = '{anzahl, plural, one {# письмо} few {# письма} other {# писем}}';
    starte(sprache('ru', { 'suche.anzahl': faelle }));
    const zwei = angabe('suche.anzahl', { anzahl: 2 });
    expect(texte.t('suche.anzahl', { anzahl: 1 })).not.toContain('Dokumente');
    expect(texte.t('suche.anzahl', { anzahl: 1200 })).toContain('1.200 Dokumente');

    await texte.wechsle('ru');
    expect(texte.t(zwei)).toBe('2 письма');
    expect(texte.t('suche.anzahl', { anzahl: 5 })).toBe('5 писем');
    const saetze = angabe('allgemein.saetze', {
      erster: zwei,
      zweiter: angabe('allgemein.wortlaut', { text: ['a', zwei] }),
    });
    expect(texte.t(saetze)).toBe('2 письма a\n2 письма');
  });

  it('schreiben Zahlen, Tage und Aufzählungen wie die Sprache', async () => {
    starte(sprache('en'), sprache('ar', {}, 'rtl'));
    expect(texte.zahl(1234.5)).toBe('1.234,5');
    expect(texte.kalendertag('2025-11-03')).toBe('3. November 2025');
    expect(texte.aufzaehlung(['a', 'b', 'c'])).toBe('a, b und c');

    await texte.wechsle('en');
    expect(texte.zahl(1234.5)).toBe('1,234.5');
    expect(texte.kalendertag('2025-11-03')).toBe('November 3, 2025');
    expect(texte.aufzaehlung(['a', 'b'], 'disjunction')).toBe('a or b');

    await texte.wechsle('ar');
    expect(texte.zahl(12)).toBe('12');
  });

  it('halten eingesetzte Namen beisammen, wo von rechts nach links geschrieben wird', async () => {
    starte(sprache('ar', { 'dokument.von': 'ا {namen} ب' }, 'rtl'));
    await texte.wechsle('ar');
    expect(document.documentElement.dir).toBe('rtl');
    expect(document.documentElement.lang).toBe('ar');
    expect(texte.t('dokument.von', { namen: 'Max (3)' })).toBe('ا \u2068Max (3)\u2069 ب');
    expect(texte.teile('dokument.von', 'namen')).toEqual({ davor: 'ا ', danach: ' ب' });
    await texte.wechsle('de');
    expect(document.documentElement.dir).toBe('ltr');
  });

  it('bleiben bei der letzten Wahl, auch wenn eine frühere später lädt', async () => {
    let fertig!: () => void;
    const langsam = {
      ...sprache('en'),
      laden: () =>
        new Promise<{ default: Uebersetzung }>((r) => (fertig = () => r({ default: {} }))),
    };
    starte(langsam, sprache('fr'));
    const erste = texte.wechsle('en');
    await texte.wechsle('fr');
    fertig();
    await erste;
    expect(texte.sprache().code).toBe('fr');
  });

  it('finden die Sprache zum Kürzel des Browsers', () => {
    const zh = { ...sprache('zh-Hans'), auch: ['zh-CN'] };
    const angebot = [DEUTSCH, sprache('pt'), zh, { ...sprache('fil'), auch: ['tl'] }];
    expect(finde('de-AT', angebot)).toBe(DEUTSCH);
    expect(finde('pt-BR', angebot)?.code).toBe('pt');
    expect(finde('ZH-cn', angebot)).toBe(zh);
    expect(finde('tl-PH', angebot)?.code).toBe('fil');
    expect(finde('sv', angebot)).toBeUndefined();
    expect(finde('en-US', PROBESPRACHEN)).toBeUndefined();
  });

  it('tragen in jeder Sprache außer Deutsch den Hinweis auf KI', async () => {
    const schluessel: Schluessel = 'sprache.kiHinweis';
    starte(...PROBESPRACHEN, sprache('nl'));
    const hinweis = TestBed.createComponent(KiHinweis);
    const text = async () => {
      await hinweis.whenStable();
      return (hinweis.nativeElement as HTMLElement).textContent;
    };
    expect(await text()).toBe('');
    for (const { code, laden } of PROBESPRACHEN) {
      await texte.wechsle(code);
      expect(await text()).toBe((await laden()).default[schluessel]);
    }
    await texte.wechsle('nl');
    expect(await text()).toContain('mit KI erzeugt');
  });
});
