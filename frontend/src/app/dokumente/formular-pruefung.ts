import {
  Component,
  DOCUMENT,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  linkedSignal,
  signal,
  viewChild,
  viewChildren,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Symbolbild } from '../bausteine/symbol';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Betrachter } from './betrachter';
import { type Fakt, Faktkarte } from './faktkarte';
import { Fassungsliste } from './fassungsliste';
import { FormularAbschreibliste } from './formular-abschreibliste';
import { type Feld, FormularFeld } from './formular-feld';
import { feldname } from './formular-feldname';
import type { Lage } from './formular-lage';
import { FormularSchieber } from './formular-schieber';
import { FormularSeitenbild } from './formular-seitenbild';

type Ansicht = 'ORIGINAL' | 'AUSGEFUELLT' | 'BEIDE';

const ANSICHTEN: readonly { art: Ansicht; name: Schluessel }[] = [
  { art: 'BEIDE', name: 'formular.nebeneinander' },
  { art: 'ORIGINAL', name: 'formular.original' },
  { art: 'AUSGEFUELLT', name: 'formular.ausgefuellt' },
];

const STUFEN = [100, 150, 200, 300];

/** Erst ab hier ist neben den Feldern Platz für zwei Seiten. Steht so auch im Stylesheet. */
const BREIT = '(min-width: 1200px)';

/** Dort beginnt neuer Text, bis die Person ihn an seinen Platz bringt. */
const EIGENES: Lage = [1000, 1000, 5000, 1200];

/** Dort beginnt die Unterschrift, so groß wie von Hand geschrieben. */
const EIGENE_UNTERSCHRIFT: Lage = [1000, 1000, 4000, 1500];

/** Was gerade seinen Platz sucht. Ohne Feld ist es neu: Text oder die Unterschrift. */
interface Geschobenes {
  feld?: Feld;
  unterschrift: boolean;
  lage: Lage;
}

/** Ein vorausgefülltes Formular prüfen, ändern und fertigstellen. Links die Seiten, rechts die Felder. */
@Component({
  selector: 'app-formular-pruefung',
  imports: [
    Betrachter,
    Faktkarte,
    Fassungsliste,
    FormularAbschreibliste,
    FormularFeld,
    FormularSchieber,
    FormularSeitenbild,
    Knopf,
    RouterLink,
    Seite,
    Symbolbild,
  ],
  templateUrl: './formular-pruefung.html',
  styleUrls: ['./einordnung-abschnitt.css', './formular-pruefung.css'],
  host: { '[class.druckt]': '!!druckseiten()' },
})
export class FormularPruefung {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly fenster = inject(DOCUMENT).defaultView;
  private readonly weg = inject(ActivatedRoute);
  private readonly pfad = toSignal(this.weg.paramMap, { requireSync: true });
  private readonly angaben = toSignal(this.weg.queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly nummer = computed(() => Number(this.pfad().get('nummer')) || 0);
  /** Mit den eigenen Angaben, auch wenn es jemand anderen betrifft. */
  protected readonly trotzdem = computed(() => this.angaben().get('trotzdem') === 'true');

  private readonly fuerNummer = () => ({ pfad: { nummer: this.nummer() } });
  protected readonly einzelheiten = lies('/api/dokumente/{nummer}', this.fuerNummer);
  protected readonly inhalt = lies('/api/dokumente/{nummer}/inhalt', this.fuerNummer);
  protected readonly formular = lies('/api/dokumente/{nummer}/formular', () => ({
    pfad: { nummer: this.nummer() },
    suche: { trotzdem: this.trotzdem() || undefined },
  }));
  protected readonly titel = computed(() =>
    this.einzelheiten.hasValue()
      ? this.einzelheiten.value().dokument.titel
      : this.t('formular.pruefen.titel'),
  );
  protected readonly ansicht = computed(() =>
    this.formular.hasValue() ? this.formular.value() : undefined,
  );
  protected readonly erlaubt = computed(
    () => this.ansicht()?.lage === 'BEREIT' && (this.ansicht()!.fuerMich || this.trotzdem()),
  );
  /** Ist es erledigt, zählt nur noch, was abgelegt ist. Die eigenen Angaben können inzwischen andere sein. */
  protected readonly bearbeitbar = computed(
    () => this.erlaubt() && !this.ansicht()!.erledigt && !this.ansicht()!.email,
  );
  /** Zu Word-Dateien gibt es keine Bilder. */
  protected readonly alsBild = computed(
    () => this.inhalt.hasValue() && this.inhalt.value().alsBild,
  );
  protected readonly seiten = computed(() =>
    this.inhalt.hasValue() ? this.inhalt.value().seiten : 0,
  );

  /** Je Seite des Formulars ihre Felder. Ein Hinweis zur Anschrift gilt für mehrere, steht aber nur einmal da. */
  protected readonly gruppen = computed(() => {
    const gezeigt = new Set<string>();
    const gruppen = new Map<number, { feld: Feld; hinweis?: string }[]>();
    for (const feld of this.ansicht()?.felder ?? []) {
      const text = feld.wert?.hinweis && this.t(feld.wert.hinweis);
      const hinweis = text && !gezeigt.has(text) ? text : undefined;
      if (hinweis) {
        gezeigt.add(hinweis);
      }
      gruppen.set(feld.seite, [...(gruppen.get(feld.seite) ?? []), { feld, hinweis }]);
    }
    return [...gruppen].map(([seite, felder]) => ({ seite, felder }));
  });
  protected readonly gefuellte = computed(
    () => (this.ansicht()?.felder ?? []).filter(({ wert }) => wert).length,
  );
  protected readonly leere = computed(
    () => (this.ansicht()?.felder.length ?? 0) - this.gefuellte(),
  );
  protected readonly gelbe = computed(
    () => (this.ansicht()?.felder ?? []).filter(({ wert }) => wert?.pruefen).length,
  );
  /** Von einem Bild abgelesen. Eine Anschrift füllt mehrere Felder und ist nur einmal zu prüfen. */
  protected readonly ungeprueft = computed(() => {
    const fakten = new Map<string, Fakt>();
    for (const { wert } of this.ansicht()?.felder ?? []) {
      if (wert?.fakt?.pruefung === 'OFFEN') {
        fakten.set(wert.fakt.id, wert.fakt);
      }
    }
    return [...fakten.values()];
  });

  protected readonly ansichten = ANSICHTEN;
  protected readonly gewaehlt = signal<Ansicht>(
    this.fenster?.matchMedia?.(BREIT).matches ? 'BEIDE' : 'AUSGEFUELLT',
  );
  protected readonly seite = linkedSignal({ source: this.nummer, computation: () => 1 });
  protected readonly stufen = STUFEN;
  protected readonly stufe = signal(0);
  protected readonly gezeigt = linkedSignal<number, Feld | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  /** Ein Scan oder Foto: Nur dort haben Felder keinen festen Platz. */
  protected readonly aufPapier = computed(() => !!this.ansicht()?.ohneFelder && this.alsBild());
  /** Fehlt, wenn sich das Formular an jemand anderen richtet. Dann lässt sich dort nicht unterschreiben. */
  protected readonly unterschrift = computed(() =>
    this.ansicht()?.fuerMich ? this.ansicht()!.unterschrift : undefined,
  );
  /** Ob sie in der ausgefüllten Fassung zu sehen ist. */
  protected readonly unterschrieben = computed(
    () =>
      !!this.ansicht()?.felder.some(({ wert, lage }) => wert?.quelle === 'UNTERSCHRIFT' && lage),
  );
  private readonly unsicher = computed(() => !!this.ansicht()?.unsicher);
  protected readonly ohnePlatz = computed(() =>
    this.aufPapier() ? this.ansicht()!.felder.filter(({ wert, lage }) => wert && !lage).length : 0,
  );
  /** Statt der Felder nur, was in welches gehört. */
  protected readonly abschreiben = linkedSignal(() => this.unsicher());
  protected readonly schiebt = linkedSignal<number, Geschobenes | undefined>({
    source: this.nummer,
    computation: () => undefined,
  });
  protected readonly geschoben = computed(() => {
    const feld = this.schiebt()?.feld;
    return feld && feldname(feld, this.t);
  });
  protected readonly markiert = computed(() => {
    const schiebt = this.schiebt();
    if (schiebt) {
      return schiebt.lage;
    }
    const feld = this.gezeigt();
    return feld?.seite === this.seite() ? feld.lage : undefined;
  });
  protected readonly original = computed(
    () => `/api/dokumente/${this.nummer()}/seiten/${this.seite()}/bild?ngsw-bypass`,
  );
  /** Ändert sich ein Wert, braucht das Bild eine neue Adresse. */
  protected readonly entwurf = computed(() => `${this.bild(this.seite())}&stand=${this.stand()}`);
  protected readonly datei = computed(
    () => `/api/dokumente/${this.nummer()}/formular/datei?ngsw-bypass${this.zusatz()}`,
  );
  private readonly stand = computed(() => this.ansicht()?.stand);
  private readonly zusatz = computed(() => (this.trotzdem() ? '&trotzdem=true' : ''));
  private readonly bilder = viewChildren(FormularSeitenbild);

  /** Adressen der Seiten, solange sie gedruckt werden. */
  protected readonly druckseiten = signal<string[] | undefined>(undefined);
  private geladen = 0;

  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly laeuft = signal(false);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');

  private bild(seite: number) {
    return `/api/dokumente/${this.nummer()}/formular/seiten/${seite}/bild?ngsw-bypass${this.zusatz()}`;
  }

  protected zeigt(art: Ansicht) {
    return this.gewaehlt() === art || this.gewaehlt() === 'BEIDE';
  }

  protected blaettere(schritt: number) {
    this.seite.update((seite) => Math.min(Math.max(1, seite + schritt), this.seiten()));
  }

  /** @param springe auch dorthin blättern. Beim Bearbeiten genügt am Handy der Rahmen, sonst wäre das Feld weg */
  protected zeige(feld: Feld, springe: boolean) {
    if (!feld.lage) {
      return;
    }
    this.gezeigt.set(feld);
    this.seite.set(feld.seite);
    if (springe) {
      this.bilder().forEach((bild) => bild.zeigeStelle());
    }
  }

  /**
   * @param feld fehlt bei etwas Neuem
   * @param unterschrift die eigene Unterschrift an einer frei gewählten Stelle
   */
  protected beginneSchieben(
    feld?: Feld,
    unterschrift = !!feld?.eigenes && feld.art === 'UNTERSCHRIFT',
  ) {
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    if (!this.zeigt('AUSGEFUELLT')) {
      this.gewaehlt.set('AUSGEFUELLT');
    }
    if (feld) {
      this.seite.set(feld.seite);
    }
    const neu = unterschrift || feld?.art === 'UNTERSCHRIFT' ? EIGENE_UNTERSCHRIFT : EIGENES;
    this.schiebt.set({ feld, unterschrift, lage: feld?.lage ?? neu });
  }

  protected schiebeNach(lage: Lage) {
    this.schiebt.update((alt) => alt && { ...alt, lage });
  }

  /** Für `app-formular`, das Fehler selbst zeigt. */
  protected readonly setzeHin = async ({ wert }: Record<string, string>) => {
    const { feld, lage, unterschrift } = this.schiebt()!;
    const inhalt = { seite: this.seite(), lage: [...lage] };
    if (feld) {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/formular/felder/{nr}/lage', {
        pfad: { nummer: this.nummer(), nr: feld.nr },
        inhalt,
      });
      if (feld.art === 'UNTERSCHRIFT' && !feld.wert) {
        await this.trageEin(feld.nr, 'x');
      }
    } else {
      const { nr } = await this.aenderung.sende('post', '/api/dokumente/{nummer}/formular/felder', {
        pfad: { nummer: this.nummer() },
        inhalt: { ...inhalt, unterschrift },
      });
      if (!unterschrift) {
        await this.trageEin(nr, wert);
      }
    }
    this.schiebt.set(undefined);
    this.gezeigt.set(undefined);
    this.geaendert(
      feld?.wert || (feld && feld.art !== 'UNTERSCHRIFT')
        ? angabe('formular.gemeldet.verschoben', { feld: feldname(feld, this.t) })
        : angabe(
            feld || unterschrift
              ? 'formular.gemeldet.unterschrieben'
              : 'formular.gemeldet.ergaenzt',
          ),
    );
  };

  private trageEin(nr: number, wert: string) {
    return this.aenderung.sende('put', '/api/dokumente/{nummer}/formular/felder/{nr}', {
      pfad: { nummer: this.nummer(), nr },
      inhalt: { wert },
    });
  }

  protected legeZurueck(feld: Feld) {
    this.gezeigt.set(undefined);
    return this.sende(
      () =>
        this.aenderung.sende('delete', '/api/dokumente/{nummer}/formular/felder/{nr}/lage', {
          pfad: { nummer: this.nummer(), nr: feld.nr },
        }),
      feld.eigenes
        ? angabe(
            feld.art === 'UNTERSCHRIFT'
              ? 'formular.gemeldet.unterschriftEntfernt'
              : 'formular.gemeldet.entfernt',
          )
        : angabe('formular.gemeldet.zurueckgelegt', { feld: feldname(feld, this.t) }),
    );
  }

  protected geaendert(meldung: Angabe) {
    this.formular.reload();
    this.melde(meldung);
  }

  protected nimmMeine() {
    void this.router.navigate([], { queryParams: { trotzdem: true }, relativeTo: this.weg });
  }

  protected setze(erledigt: boolean, fassung: boolean) {
    const unterschrieben = this.unterschrieben();
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/formular', {
          pfad: { nummer: this.nummer() },
          inhalt: { erledigt, fassung, trotzdem: this.trotzdem() },
        }),
      angabe(
        fassung
          ? unterschrieben
            ? 'formular.gemeldet.unterschriebenAbgelegt'
            : 'formular.gemeldet.abgelegt'
          : erledigt
            ? 'formular.gemeldet.erledigt'
            : 'formular.gemeldet.offen',
      ),
    );
  }

  /** Danach lässt sich das Formular wieder ändern. */
  protected verwirfEmail(id: string) {
    return this.sende(
      () => this.aenderung.sende('delete', '/api/versand/{id}', { pfad: { id } }),
      angabe('formular.gemeldet.emailVerworfen'),
    );
  }

  private async sende(aufruf: () => Promise<unknown>, meldung: Angabe) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    try {
      await aufruf();
      this.formular.reload();
      this.melde(meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  /** Der Knopf, der gerade den Fokus hatte, verschwindet oft. Leer nimmt die Meldung keinen an. */
  private melde(meldung: Angabe) {
    this.fehler.set(undefined);
    this.meldung.set(meldung);
    afterNextRender(() => this.gemeldet()?.nativeElement.focus(), { injector: this.injector });
  }

  /** Druckt die Seiten als Bilder. Den Druck einer Datei kann eine Seite im Browser nicht anstoßen. */
  protected drucke() {
    this.geladen = 0;
    this.fehler.set(undefined);
    this.druckseiten.set(
      Array.from({ length: this.seiten() }, (_, i) => `${this.bild(i + 1)}&druck=true`),
    );
  }

  protected seiteGeladen() {
    if (++this.geladen === this.druckseiten()?.length) {
      this.fenster?.addEventListener('afterprint', () => this.druckseiten.set(undefined), {
        once: true,
      });
      this.fenster?.print();
    }
  }

  protected druckGescheitert() {
    this.druckseiten.set(undefined);
    this.fehler.set(angabe('formular.bildFehlt'));
  }
}
