import {
  Component,
  type ElementRef,
  computed,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { ortspfad, zurAuswahl } from '../ablageorte/orte';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Dokument, kurzbeschreibung } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilter } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';

/**
 * Papier, das noch in seinen Ordner muss, nach Ordnern. Bestätigt ist es erst, wenn jemand es hier sagt.
 * Gedruckt ist die Seite der Laufzettel dazu.
 */
@Component({
  selector: 'app-abheften',
  imports: [Formular, Knopf, Personenwahl, RouterLink, Seite],
  templateUrl: './abheften.html',
  styleUrls: ['./eingang.css', './abheften.css'],
})
export class Abheften {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly aenderung = inject(Aenderung);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly heute = this.texte.tag(new Date().toISOString());
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);

  protected readonly liste = lies('/api/abheften', () => ({ suche: vorfilter(this.wer()) }));
  protected readonly dokumente = computed(() =>
    this.liste.hasValue() ? this.liste.value().dokumente : [],
  );
  /** Je Ablageort, in der Reihenfolge der Liste. */
  protected readonly gruppen = computed(() => {
    const gruppen = new Map<string, { id: string; ort: string; dokumente: Dokument[] }>();
    for (const dokument of this.dokumente()) {
      const { ortId = '', ort } = dokument.original;
      const gruppe = gruppen.get(ortId) ?? { id: ortId, ort: ortspfad(ort), dokumente: [] };
      gruppe.dokumente.push(dokument);
      gruppen.set(ortId, gruppe);
    }
    return [...gruppen.values()];
  });

  /** Nummern der angekreuzten. Was nicht mehr in der Liste steht, ist auch nicht mehr gewählt. */
  protected readonly gewaehlt = linkedSignal<Dokument[], ReadonlySet<number>>({
    source: this.dokumente,
    computation: (dokumente, vorher) =>
      new Set(dokumente.map((d) => d.nummer).filter((nr) => vorher?.value.has(nr))),
  });
  protected readonly auswahl = computed(() =>
    this.dokumente().filter((d) => this.gewaehlt().has(d.nummer)),
  );
  /** Das Formular für einen anderen Platz ist offen. */
  protected readonly offen = signal(false);
  protected readonly orte = lies('/api/orte', () => (this.offen() ? {} : undefined));
  protected readonly zurWahl = computed(() =>
    zurAuswahl(this.orte.hasValue() ? this.orte.value() : []),
  );

  protected readonly laeuft = signal(false);
  /** Was zuletzt geschah. */
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');

  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.liste.hasValue()) {
      return this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    const { anzahl } = this.liste.value();
    return anzahl ? angabe('abheften.anzahl', { anzahl }) : angabe('abheften.leer');
  });

  protected kurz(dokument: Dokument) {
    return kurzbeschreibung(dokument, this.texte);
  }

  protected waehlePerson(wer: string | null) {
    this.vergiss();
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }

  protected wieViele(dokumente: readonly Dokument[]) {
    return dokumente.filter((d) => this.gewaehlt().has(d.nummer)).length;
  }

  protected kreuzeAn(dokumente: readonly Dokument[], an: boolean) {
    this.gewaehlt.update((vorher) => {
      const danach = new Set(vorher);
      for (const { nummer } of dokumente) {
        if (an) {
          danach.add(nummer);
        } else {
          danach.delete(nummer);
        }
      }
      return danach;
    });
    if (!this.gewaehlt().size) {
      this.offen.set(false);
    }
  }

  protected schalte() {
    this.vergiss();
    this.offen.update((offen) => !offen);
  }

  protected drucke() {
    window.print();
  }

  /** Jedes liegt an dem Ort, der bei ihm steht. */
  protected async liegtDort(dokumente: readonly Dokument[]) {
    await this.melde(
      dokumente.map((d) => ({ nummer: d.nummer, ort: d.original.ortId })),
      'BESTAETIGT',
    );
  }

  protected async vernichtet() {
    await this.melde(
      this.auswahl().map(({ nummer }) => ({ nummer })),
      'VERNICHTET',
    );
  }

  protected readonly liegtWoanders = async ({ ort }: Record<string, string>) => {
    await this.melde(
      this.auswahl().map(({ nummer }) => ({ nummer, ort })),
      'BESTAETIGT',
    );
  };

  private async melde(
    dokumente: { nummer: number; ort?: string }[],
    zustand: 'BESTAETIGT' | 'VERNICHTET',
  ) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.vergiss();
    try {
      await this.aenderung.sende('post', '/api/abheften', { inhalt: { dokumente, zustand } });
      const anzahl = dokumente.length;
      this.ergebnis.set(
        zustand === 'BESTAETIGT'
          ? angabe('abheften.bestaetigt', { anzahl })
          : angabe('abheften.istVernichtet', { anzahl }),
      );
      this.gewaehlt.set(new Set());
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
    this.offen.set(false);
    this.liste.reload();
    // Der angetippte Knopf verschwindet gleich mit seinem Dokument.
    this.meldung().nativeElement.focus();
  }

  private vergiss() {
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
  }
}
