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
import { besitzerVon } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Erwartung = components['schemas']['Erwartung'];

/** So viele Tage stehen höchstens da. Wer einen abhakt, sieht den nächsten. */
const FEHLENDE_HOECHSTENS = 6;

const RHYTHMUS = {
  MONAT: angabe('erwartung.rhythmus.monat'),
  QUARTAL: angabe('erwartung.rhythmus.quartal'),
  HALBJAHR: angabe('erwartung.rhythmus.halbjahr'),
  JAHR: angabe('erwartung.rhythmus.jahr'),
};

/** Was regelmäßig kommt, was davon fehlt und worauf die App achten soll. */
@Component({
  selector: 'app-regelmaessig',
  imports: [Knopf, NgTemplateOutlet, Personenwahl, RouterLink, Seite],
  templateUrl: './regelmaessig.html',
  styleUrls: ['./ueberblick.css', './regelmaessig.css'],
})
export class Regelmaessig {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly aenderung = inject(Aenderung);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly hoechstens = FEHLENDE_HOECHSTENS;
  protected readonly rhythmus = RHYTHMUS;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly liste = lies('/api/erwartungen', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));

  protected readonly gruppen = computed(() => {
    const alle = this.liste.hasValue() ? this.liste.value() : [];
    const erwartet = alle.filter(({ zustand }) => zustand === 'ERWARTET');
    return [
      { titel: angabe('erwartung.fehlende'), eintraege: erwartet.filter((e) => e.fehlt.length) },
      {
        titel: angabe('erwartung.vorschlaege'),
        eintraege: alle.filter(({ zustand }) => zustand === 'VORSCHLAG'),
      },
      { titel: angabe('erwartung.erwartete'), eintraege: erwartet.filter((e) => !e.fehlt.length) },
    ].filter(({ eintraege }) => eintraege.length);
  });
  protected readonly aus = computed(() =>
    this.liste.hasValue() ? this.liste.value().filter(({ zustand }) => zustand === 'AUS') : [],
  );
  protected readonly ausOffen = signal(false);
  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.liste.hasValue()) {
      return this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    if (!this.gruppen().length) {
      return angabe('erwartung.leer');
    }
    const anzahl = this.liste
      .value()
      .filter(({ zustand }) => zustand === 'ERWARTET')
      .reduce((summe, { fehlt }) => summe + fehlt.length, 0);
    return angabe('erwartung.anzahl', { anzahl });
  });

  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);
  private readonly gemeldet = viewChild<ElementRef<HTMLElement>>('gemeldet');

  protected name({ art, absender }: Erwartung) {
    return this.t('erwartung.name', { art, absender });
  }

  protected wem({ dokument, nummer }: Erwartung) {
    const wer = besitzerVon(dokument, this.texte);
    return nummer ? `${wer} · ${this.t('erwartung.nummer', { nummer })}` : wer;
  }

  protected erinnere(erwartung: Erwartung, erinnern: boolean) {
    const name = this.name(erwartung);
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/erwartungen/{nummer}', {
          pfad: { nummer: erwartung.dokument.nummer },
          inhalt: { erinnern },
        }),
      erinnern
        ? angabe('erwartung.gemeldet.an', { name })
        : angabe('erwartung.gemeldet.aus', { name }),
    );
  }

  protected setzeEntfallen(erwartung: Erwartung, tag: string, entfallen: boolean) {
    const angaben = { tag: this.texte.kalendertag(tag) };
    return this.sende(
      () =>
        this.aenderung.sende('put', '/api/erwartungen/{nummer}/entfallen', {
          pfad: { nummer: erwartung.dokument.nummer },
          inhalt: { tag, entfallen },
        }),
      entfallen
        ? angabe('erwartung.gemeldet.entfallen', angaben)
        : angabe('erwartung.gemeldet.fehltDoch', angaben),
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
      this.meldung.set(meldung);
      // Der Knopf, der gerade den Fokus hatte, verschwindet gleich. Solange die Meldung leer ist, nimmt sie keinen an.
      afterNextRender(() => this.gemeldet()?.nativeElement.focus(), { injector: this.injector });
      this.liste.reload();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  protected waehlePerson(wer: string | null) {
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }
}
