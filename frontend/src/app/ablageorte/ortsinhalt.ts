import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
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
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Dokument, kurzbeschreibung } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilter } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { ortspfad } from './orte';

const JE_TEIL = 50;

/**
 * Was in einem Ordner, einer Kiste oder an einem anderen Ablageort liegt. Hierher führt der QR-Code auf dem Etikett,
 * deshalb lässt sich hier auch bestätigen, was gerade hineinkam.
 */
@Component({
  selector: 'app-ortsinhalt',
  imports: [Knopf, NgTemplateOutlet, Personenwahl, RouterLink, Seite],
  templateUrl: './ortsinhalt.html',
  styleUrls: ['../eingang/eingang.css', './ortsinhalt.css'],
})
export class Ortsinhalt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly aenderung = inject(Aenderung);
  private readonly weg = inject(ActivatedRoute);
  private readonly pfad = toSignal(this.weg.paramMap, { requireSync: true });
  private readonly angaben = toSignal(this.weg.queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly ortspfad = ortspfad;
  protected readonly alle = ALLE;

  private readonly nummer = computed(() => {
    const nummer = this.pfad().get('nummer') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly teil = computed(() => Math.max(1, Number(this.angaben().get('teil')) || 1));

  protected readonly inhalt = lies('/api/orte/{nummer}/inhalt', () => {
    const nummer = this.nummer();
    return nummer === undefined
      ? undefined
      : { pfad: { nummer }, suche: { ...vorfilter(this.wer()), seite: this.teil() - 1 } };
  });
  protected readonly da = computed(() =>
    this.inhalt.hasValue() ? this.inhalt.value() : undefined,
  );
  protected readonly fehlt = computed(() => {
    const fehler = this.inhalt.error();
    return (
      this.nummer() === undefined || (fehler instanceof HttpErrorResponse && fehler.status === 404)
    );
  });
  private readonly orte = lies('/api/orte');
  /** Orte direkt in diesem. */
  protected readonly darin = computed(() => {
    const id = this.da()?.ort.id;
    return id && this.orte.hasValue()
      ? this.orte.value().filter(({ elternId }) => elternId === id)
      : [];
  });
  protected readonly anzahl = computed((): Angabe | undefined => {
    const anzahl = this.da()?.liegtHier.gesamt;
    if (anzahl === undefined) {
      return undefined;
    }
    return this.wer() === ALLE
      ? angabe('ortsinhalt.anzahl', { anzahl })
      : this.wer()
        ? angabe('ortsinhalt.anzahlPerson', { anzahl })
        : angabe('ortsinhalt.anzahlMeine', { anzahl });
  });
  protected readonly anzahlTeile = computed(() =>
    Math.ceil((this.da()?.liegtHier.gesamt ?? 0) / JE_TEIL),
  );

  protected readonly offene = computed(() => this.da()?.fehltNoch.dokumente ?? []);
  /** Nummern der angekreuzten. Vorausgewählt ist nichts, denn nur ein Mensch weiß, was er hineingelegt hat. */
  protected readonly gewaehlt = linkedSignal<Dokument[], ReadonlySet<number>>({
    source: this.offene,
    computation: (dokumente, vorher) =>
      new Set(dokumente.map((d) => d.nummer).filter((nr) => vorher?.value.has(nr))),
  });

  protected readonly laeuft = signal(false);
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');

  protected kurz(dokument: Dokument) {
    return kurzbeschreibung(dokument, this.texte);
  }

  /** Wo genau innerhalb dieses Orts, zum Beispiel in welchem Register. */
  protected genauer({ original }: Dokument) {
    return ortspfad(original.ort.slice(this.da()?.pfad.length));
  }

  protected waehlePerson(wer: string | null) {
    this.vergiss();
    void this.router.navigate([], {
      queryParams: { wer, teil: null },
      queryParamsHandling: 'merge',
    });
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
  }

  protected async bestaetige() {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.vergiss();
    // Jedes dort, wohin es gehört, das kann auch ein Register in diesem Ordner sein.
    const dokumente = this.offene()
      .filter(({ nummer }) => this.gewaehlt().has(nummer))
      .map(({ nummer, original }) => ({ nummer, ort: original.ortId }));
    try {
      await this.aenderung.sende('post', '/api/abheften', {
        inhalt: { dokumente, zustand: 'BESTAETIGT' },
      });
      this.ergebnis.set(angabe('abheften.bestaetigt', { anzahl: dokumente.length }));
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
    this.gewaehlt.set(new Set());
    this.inhalt.reload();
    // Der angetippte Knopf verschwindet.
    this.meldung().nativeElement.focus();
  }

  private vergiss() {
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
  }
}
