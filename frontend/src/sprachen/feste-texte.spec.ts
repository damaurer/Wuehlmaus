import { type TmplAstNode, parseTemplate } from '@angular/compiler';
import { readFileSync, readdirSync } from 'node:fs';
import deutsch from './de.json';

/** Heißt in jeder Sprache so. */
const ERLAUBT = ['Wühlmaus'];
/** Was die Person so eingeben muss oder was das LLM so schreibt. Verstanden wird beides nur auf Deutsch. */
const AUFTRAEGE = [
  '„Öffne Dokument 12“',
  '„Wie weit ist das Einlesen?“',
  '„Wo sind die Einstellungen?“',
  '„Benenne Dokument 12 in Mietvertrag um“',
  'Suche bei allen',
  'Suche das im Web',
  'Dazu habe ich nichts gefunden.',
];
/** Namen von Tasten, Klassen des Browsers und Ähnliches. */
const TECHNISCH = /^(Enter|Escape|Failed to fetch.*)$/;

const VORGELESEN =
  /^(alt|title|placeholder|label|titel|hilfe|aria-(label|description|roledescription|valuetext))$/;

const dateien = readdirSync('src/app', { recursive: true, encoding: 'utf8' })
  .filter((datei) => /\.(ts|html)$/.test(datei) && !/\.(spec|testhilfe)\.ts$/.test(datei))
  .filter((datei) => !datei.endsWith('beschreibung.ts'))
  .map((datei) => ({ datei, inhalt: readFileSync(`src/app/${datei}`, 'utf8') }));

/** Zeichenketten, die nach Deutsch aussehen: ein Umlaut oder vorn ein großgeschriebenes Wort. */
function festeZeichenketten(quelltext: string) {
  const ohneKommentare = quelltext
    .replace(/\/\*[\s\S]*?\*\/|<!--[\s\S]*?-->/g, '')
    .replace(/(^|\s)\/\/.*$/gm, '')

    .replace(/components\['schemas'\]\['\w+'\]/g, '')
    .replace(/console\.\w+\([^)]*\)|new Error\([^)]*\)/g, '');
  return [...ohneKommentare.matchAll(/'((?:[^'\\\n]|\\.)*)'|`((?:[^`\\]|\\.)*)`/g)]
    .map(([, einfach, vorlage]) => einfach ?? vorlage)
    .filter((text) => !/^\s*[<:@.]/.test(text))
    .filter((text) => /[äöüßÄÖÜ„“]/.test(text) || /^\p{Lu}\p{Ll}+([\s.,:!?…]|$)/u.test(text))
    .filter((text) => ![...ERLAUBT, ...AUFTRAEGE].includes(text) && !TECHNISCH.test(text));
}

/** Text zwischen den Elementen und in Attributen, die jemand sieht oder hört. */
function festeTexte(vorlage: string) {
  const funde: string[] = [];
  const pruefe = (text: string) => {
    const rest = ERLAUBT.reduce((r, wort) => r.replaceAll(wort, ''), text);
    if (/\p{L}/u.test(rest)) {
      funde.push(text.trim());
    }
  };
  const besuche = (knoten: unknown) => {
    if (Array.isArray(knoten)) {
      knoten.forEach(besuche);
    } else if (typeof knoten === 'object' && knoten) {
      const art = knoten.constructor.name;
      const { value, attributes, ...rest } = knoten as Record<string, unknown>;
      if (/^_?Text(\$\d+)?$/.test(art) && typeof value === 'string') {
        pruefe(value);
      } else if (/^_?BoundText(\$\d+)?$/.test(art)) {
        const { ast } = value as { ast: { strings: string[] } };
        ast.strings.forEach(pruefe);
      } else if (Array.isArray(attributes)) {
        for (const attribut of attributes as { name: string; value: string }[]) {
          if (VORGELESEN.test(attribut.name)) {
            pruefe(attribut.value);
          }
        }
      }
      for (const [feld, wert] of Object.entries(rest)) {
        if (/^(children|branches|cases|groups|empty|loading|placeholder|error)$/.test(feld)) {
          besuche(wert);
        }
      }
    }
  };
  const knoten: TmplAstNode[] = parseTemplate(vorlage, 'ansicht.html').nodes;
  besuche(knoten);
  return funde;
}

const vorlagen = dateien.flatMap(({ datei, inhalt }) =>
  datei.endsWith('.html')
    ? [{ datei, vorlage: inhalt }]
    : [...inhalt.matchAll(/template:\s*(?:`([\s\S]*?)`|'(.*)')/g)].map(([, lang, kurz]) => ({
        datei,
        vorlage: (lang ?? kurz).replaceAll("\\'", "'"),
      })),
);

describe('Feste Texte', () => {
  it('stehen in keiner Vorlage', () => {
    expect(vorlagen.length).toBeGreaterThan(15);
    for (const { datei, vorlage } of vorlagen) {
      expect(festeTexte(vorlage), `${datei}: gehört in src/sprachen/de.json`).toEqual([]);
    }
  });

  it('stehen nicht im Code', () => {
    for (const { datei, inhalt } of dateien) {
      expect(festeZeichenketten(inhalt), `${datei}: gehört in src/sprachen/de.json`).toEqual([]);
    }
  });

  it('fallen auf', () => {
    expect(
      festeTexte(`
        @if (a) { <p title="Hinweis">Hallo {{ name }} du</p> } @else { <b>Wühlmaus</b> }
        @for (a of b; track a) { <i [title]="t('x')">{{ t('x') }}</i> } @empty { Leer }
        <ng-template><input placeholder="Suche" name="feld" /></ng-template>
      `),
    ).toEqual(['Hinweis', 'Hallo', 'du', 'Leer', 'Suche']);
    expect(
      festeZeichenketten(`
        a('Bitte warten'); b('öffnen'); c(\`Noch \${zahl}\`); // 'Nur ein Kommentar'
        console.error('Schade'); d('konto.titel', 'BESTAND');
      `),
    ).toEqual(['Bitte warten', 'öffnen', 'Noch ${zahl}']);
  });

  it('werden alle gebraucht', () => {
    const backend = readdirSync('../backend/src/main/java', { recursive: true, encoding: 'utf8' })
      .filter((datei) => datei.endsWith('.java'))
      .map((datei) => readFileSync(`../backend/src/main/java/${datei}`, 'utf8'));
    const quelltext = [...backend, ...dateien.map(({ inhalt }) => inhalt)]
      .join('\n')
      .replaceAll('\\', '');
    // Einmal durchgehen. Je Schlüssel alles zu durchsuchen, dauert bei so vielen zu lange.
    const genannt = new Set(
      [...quelltext.matchAll(/(["'])([^"'\s]+)(?=\1)/g)].map(([, , inhalt]) => inhalt),
    );
    const ungenutzt = Object.keys(deutsch).filter(
      (schluessel) => schluessel !== 'allgemein.wortlaut' && !genannt.has(schluessel),
    );
    expect(ungenutzt).toEqual([]);
  });
});
