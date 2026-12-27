import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  resource,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { geld } from '../ueberblick/geld';

type Spaltenwahl = components['schemas']['Spaltenwahl'];
type Feld = Exclude<keyof Spaltenwahl, 'zweck'> | 'zweck1' | 'zweck2';

const PFLICHT: readonly Feld[] = ['tag', 'betrag'];
const UEBLICH: [Feld, Schluessel][] = [
  ['tag', 'konten.spalte.tag'],
  ['betrag', 'konten.spalte.betrag'],
  ['name', 'konten.spalte.name'],
  ['iban', 'konten.spalte.iban'],
  ['zweck1', 'konten.spalte.zweck1'],
];
/** Das haben nur manche Banken. */
const SELTEN: [Feld, Schluessel][] = [
  ['zweck2', 'konten.spalte.zweck2'],
  ['haben', 'konten.spalte.haben'],
  ['richtung', 'konten.spalte.richtung'],
  ['zahler', 'konten.spalte.zahler'],
  ['konto', 'konten.spalte.konto'],
  ['waehrung', 'konten.spalte.waehrung'],
];

/** Was die App aus einem Kontoexport gelesen hat und bei CSV, welche Spalte was bedeutet. Sonst leer. */
@Component({
  selector: 'app-kontoexport-abschnitt',
  imports: [Formular, Knopf, RouterLink],
  templateUrl: './kontoexport-abschnitt.html',
  styleUrls: ['./ordnerwahl.css', './einordnung-abschnitt.css'],
  styles: `
    :host:empty {
      display: none;
    }
    p {
      font-weight: inherit;
    }
    [role='status']:empty,
    [role='alert']:empty {
      display: none;
    }
    form,
    details {
      margin-top: 10px;
    }
    details > div {
      display: flex;
      flex-direction: column;
      gap: 12px;
      margin-top: 12px;
    }
    summary {
      cursor: pointer;
    }
    h3 {
      font-size: 1rem;
    }
    .umsatz {
      display: flex;
      justify-content: space-between;
      gap: 12px;
    }
    .umsatz span {
      display: flex;
      flex-direction: column;
      min-width: 0;
    }
    .umsatz strong {
      flex: none;
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class KontoexportAbschnitt {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  protected readonly fehlertext = fehlertext;
  protected readonly ueblich = UEBLICH;
  protected readonly selten = SELTEN;
  protected readonly pflicht = PFLICHT;

  readonly nummer = input.required<number>();
  /** Im Verlauf steht etwas Neues. */
  readonly veraltet = output();

  private readonly ueberschrift = viewChild<ElementRef<HTMLElement>>('ueberschrift');
  protected readonly export = lies('/api/dokumente/{nummer}/kontoexport', () => ({
    pfad: { nummer: this.nummer() },
  }));
  protected readonly lage = computed(() =>
    this.export.hasValue() ? this.export.value().lage : 'KEINER',
  );
  protected readonly istCsv = computed(
    () => this.export.hasValue() && !!this.export.value().spalten.length,
  );
  protected readonly offen = linkedSignal(() => this.lage() === 'ZUORDNUNG_FEHLT');
  /** Was gerade im Formular steht. */
  private readonly wahl = linkedSignal(() =>
    this.export.hasValue() ? this.export.value().wahl : undefined,
  );
  protected readonly vorschau = resource({
    params: () => (this.offen() ? this.wahl() : undefined),
    loader: ({ params }) =>
      this.aenderung.sende('post', '/api/dokumente/{nummer}/kontoexport/vorschau', {
        pfad: { nummer: this.nummer() },
        inhalt: params,
      }),
  });
  protected readonly meldung = linkedSignal<number, Angabe | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly fehler = signal<Angabe | undefined>(undefined);

  /** Die Überschrift und daneben, was in der ersten Zeile steht. Manche Überschrift sagt allein zu wenig. */
  protected readonly spalten = computed(() => {
    if (!this.export.hasValue()) {
      return [];
    }
    const { spalten, beispiele } = this.export.value();
    return spalten.map((name, i) => {
      const beispiel = beispiele.map((zeile) => zeile[i]?.trim()).find((wert) => wert) ?? '';
      const kurz = beispiel.length > 30 ? `${beispiel.slice(0, 30)}…` : beispiel;
      return kurz ? `${name || i + 1} · ${kurz}` : `${name || i + 1}`;
    });
  });

  protected gewaehlt(feld: Feld, spalte: number) {
    const wahl = this.export.value()?.wahl;
    switch (feld) {
      case 'zweck1':
        return wahl?.zweck?.[0] === spalte;
      case 'zweck2':
        return wahl?.zweck?.[1] === spalte;
      default:
        return wahl?.[feld] === spalte;
    }
  }

  protected betrag(betrag: number, waehrung: string) {
    return geld(this.texte, betrag, waehrung, 'exceptZero');
  }

  protected zeige(ereignis: Event) {
    const form = ereignis.currentTarget as HTMLFormElement;
    this.wahl.set(
      ausWerten(
        Object.fromEntries([...new FormData(form)].map(([feld, wert]) => [feld, String(wert)])),
      ),
    );
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/kontoexport/spalten', {
      pfad: { nummer: this.nummer() },
      inhalt: ausWerten(werte),
    });
    this.offen.set(false);
    this.geaendert(angabe('allgemein.gespeichert'));
  };

  protected async setze(kontoexport: boolean) {
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/kontoexport', {
        pfad: { nummer: this.nummer() },
        inhalt: { kontoexport },
      });
      this.geaendert(undefined);
      this.veraltet.emit();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }

  private geaendert(meldung: Angabe | undefined) {
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
    this.ueberschrift()?.nativeElement.focus();
    this.export.reload();
  }
}

function ausWerten(werte: Record<string, string>): Spaltenwahl {
  const spalte = (feld: Feld) => (werte[feld] ? Number(werte[feld]) : undefined);
  return {
    tag: Number(werte['tag']),
    betrag: Number(werte['betrag']),
    haben: spalte('haben'),
    richtung: spalte('richtung'),
    name: spalte('name'),
    zahler: spalte('zahler'),
    iban: spalte('iban'),
    zweck: [spalte('zweck1'), spalte('zweck2')].filter((eine) => eine !== undefined),
    konto: spalte('konto'),
    waehrung: spalte('waehrung'),
  };
}
