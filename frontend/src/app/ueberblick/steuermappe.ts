import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { besitzerVon, kurzbeschreibung } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Belegformular, THEMEN } from './belegformular';

type Beleg = components['schemas']['Beleg'];
type Fehlbeleg = components['schemas']['Fehlbeleg'];

/** Die Belege eines Jahres für die Steuererklärung, nach Themen und als Paket zum Mitnehmen. */
@Component({
  selector: 'app-steuermappe',
  imports: [Belegformular, Knopf, NgTemplateOutlet, Personenwahl, RouterLink, Seite],
  templateUrl: './steuermappe.html',
  styleUrls: ['./ueberblick.css', './steuermappe.css'],
})
export class Steuermappe {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly aenderung = inject(Aenderung);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly themen = THEMEN;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  private readonly jahr = computed(() => Number(this.angaben().get('jahr')) || undefined);
  protected readonly mappe = lies('/api/steuermappe', () => ({
    suche: { ...vorfilterMitFuerMich(this.wer()), jahr: this.jahr() },
  }));

  protected readonly anzahl = computed(() =>
    this.mappe.hasValue()
      ? this.mappe.value().themen.reduce((summe, { belege }) => summe + belege.length, 0)
      : 0,
  );
  protected readonly stand = computed((): Angabe | undefined =>
    this.mappe.hasValue()
      ? angabe('steuer.stand', { jahr: String(this.mappe.value().jahr), anzahl: this.anzahl() })
      : this.mappe.isLoading()
        ? angabe('suche.wirdGeladen')
        : undefined,
  );
  protected readonly paket = computed(() => {
    const suche = new URLSearchParams();
    for (const [name, wert] of Object.entries(vorfilterMitFuerMich(this.wer()))) {
      if (wert !== undefined) {
        suche.set(name, String(wert));
      }
    }
    const jahr = this.mappe.hasValue() ? this.mappe.value().jahr : this.jahr();
    return `/api/steuermappe/${jahr}/paket?${suche.size ? `${suche}&` : ''}ngsw-bypass`;
  });

  protected readonly ausgeschlosseneOffen = signal(false);
  /** Nummer des Dokuments, dessen Angaben sich gerade ändern lassen. */
  protected readonly bearbeitet = signal<number | undefined>(undefined);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');

  protected beschreibung({ dokument }: Beleg) {
    return `${kurzbeschreibung(dokument, this.texte)} · ${besitzerVon(dokument, this.texte)}`;
  }

  protected nimmAuf({ dokument: { titel, nummer } }: Beleg) {
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/steuerbeleg', {
          pfad: { nummer },
          inhalt: { wunsch: 'AUFNEHMEN' },
        }),
      angabe('steuer.gemeldet.aufgenommen', { titel }),
    );
  }

  protected schliesseAus({ dokument: { titel, nummer } }: Beleg) {
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/steuerbeleg', {
          pfad: { nummer },
          inhalt: { wunsch: 'AUSSCHLIESSEN' },
        }),
      angabe('steuer.gemeldet.ausgeschlossen', { titel }),
    );
  }

  protected fehltNicht({ absender, dokument: { nummer } }: Fehlbeleg) {
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/dokumente/{nummer}/steuerbeleg/nachfolger', {
          pfad: { nummer },
          inhalt: { erwartet: false },
        }),
      angabe('steuer.gemeldet.fehltNicht', { absender }),
    );
  }

  protected geaendert({ dokument: { titel } }: Beleg) {
    this.bearbeitet.set(undefined);
    this.melde(angabe('steuer.gemeldet.geaendert', { titel }));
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
      this.melde(meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  private melde(meldung: Angabe) {
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich. Solange die Meldung leer ist, nimmt sie keinen an.
    afterNextRender(() => this.gemeldet()?.nativeElement.focus(), { injector: this.injector });
    this.mappe.reload();
  }

  protected waehle(queryParams: { wer: string | null } | { jahr: string }) {
    this.bearbeitet.set(undefined);
    this.meldung.set(undefined);
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge' });
  }
}
