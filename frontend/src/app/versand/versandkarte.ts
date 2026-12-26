import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  DOCUMENT,
  DestroyRef,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { type Anhang, Versandfelder, versandangaben } from './versandfelder';
import { istAuffaellig, zustandstext } from './versandliste';

type Karte = components['schemas']['Versandkarte'];

function vorhandene(anhaenge: Karte['anhaenge']): Anhang[] {
  return anhaenge.flatMap(({ dokument, fassung, name }) =>
    dokument ? [{ dokument, fassung, name }] : [],
  );
}

/** So oft fragt die Seite nach, solange sich etwas tut. */
const TAKT = 2_000;
/** So lange nach einer Suche im Postfach. */
const SUCHE = 30_000;

/**
 * Eine E-Mail in der endgültigen Fassung. Hinaus geht sie nur mit „Jetzt senden“, und dabei zählt genau das, was hier
 * zu sehen ist: Hat sich etwas geändert, lehnt das Backend ab, und die Seite zeigt es neu.
 */
@Component({
  selector: 'app-versandkarte',
  imports: [Formular, Knopf, RouterLink, Seite, Versandfelder],
  templateUrl: './versandkarte.html',
  styleUrls: ['./versand.css', './versandkarte.css'],
})
export class Versandkarte {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly dokument = inject(DOCUMENT);
  private readonly pfad = toSignal(inject(ActivatedRoute).paramMap, { requireSync: true });
  private readonly id = computed(() => this.pfad().get('id') ?? '');

  protected readonly zustandstext = zustandstext;
  protected readonly istAuffaellig = istAuffaellig;
  protected readonly karte = lies('/api/versand/{id}', () => ({ pfad: { id: this.id() } }));
  protected readonly fehlt = computed(() => {
    const fehler = this.karte.error();
    return fehler instanceof HttpErrorResponse && [400, 404].includes(fehler.status);
  });

  protected readonly bearbeitet = signal(false);
  protected readonly verwirft = signal(false);
  protected readonly anhaenge = signal<readonly Anhang[]>([]);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly laeuft = signal(false);
  private sucheBis = 0;
  /** Die Karte, auf der die Person zuletzt etwas getan hat. */
  private gemeldetZu?: Karte;
  private readonly stand = viewChild.required<ElementRef<HTMLElement>>('stand');

  constructor() {
    const uhr = setInterval(() => {
      if (!this.dokument.hidden && this.tutSichEtwas() && !this.karte.isLoading()) {
        this.karte.reload();
      }
    }, TAKT);
    inject(DestroyRef).onDestroy(() => clearInterval(uhr));
    // Was gerade noch lief, ist vorbei: Jetzt genügt der Stand.
    effect(() => {
      if (this.karte.hasValue() && this.karte.value() !== this.gemeldetZu && !this.tutSichEtwas()) {
        this.meldung.set(undefined);
      }
    });
  }

  private tutSichEtwas() {
    if (!this.karte.hasValue()) {
      return false;
    }
    const { zustand, kopie } = this.karte.value();
    return (
      zustand === 'WARTET' ||
      zustand === 'LAEUFT' ||
      (zustand !== 'OFFEN' && !kopie && Date.now() < this.sucheBis)
    );
  }

  protected bestaetige({ id, pruefwert }: Karte) {
    return this.versuche(async () => {
      await this.aenderung.sende('post', '/api/versand/{id}/bestaetigung', {
        pfad: { id },
        inhalt: { pruefwert },
      });
      this.sucheBis = Date.now() + SUCHE;
      this.melde(angabe('versand.bestaetigt'));
    });
  }

  protected bearbeite({ anhaenge }: Karte) {
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    this.anhaenge.set(vorhandene(anhaenge));
    this.bearbeitet.set(true);
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/versand/{id}', {
      pfad: { id: this.id() },
      inhalt: {
        ...versandangaben(werte, this.anhaenge()),
        antwortAuf: this.karte.value()?.antwortAuf,
        ergaenzt: this.karte.value()?.ergaenzt,
      },
    });
    this.bearbeitet.set(false);
    this.melde(undefined);
  };

  protected verwirf() {
    return this.versuche(async () => {
      await this.aenderung.sende('delete', '/api/versand/{id}', { pfad: { id: this.id() } });
      await this.router.navigate(['/versand']);
    });
  }

  protected suche() {
    return this.versuche(async () => {
      await this.aenderung.sende('post', '/api/versand/{id}/suche', { pfad: { id: this.id() } });
      this.sucheBis = Date.now() + SUCHE;
      this.melde(angabe('versand.sucht'));
    });
  }

  /** Eine eigene Karte mit eigener Bestätigung. Die alte bleibt, wie sie ist. */
  protected schreibeNeu(karte: Karte) {
    return this.versuche(async () => {
      const { postfach, antwortAuf, empfaenger, betreff, text, anhaenge, ergaenzt } = karte;
      const werte = { postfach, empfaenger, betreff, text };
      const { id } = await this.aenderung.sende('post', '/api/versand', {
        inhalt: { ...versandangaben(werte, vorhandene(anhaenge)), antwortAuf, ergaenzt },
      });
      await this.router.navigate(['/versand', id]);
    });
  }

  private async versuche(vorgang: () => Promise<void>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    try {
      await vorgang();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      this.karte.reload();
    } finally {
      this.laeuft.set(false);
      this.verwirft.set(false);
    }
  }

  private melde(meldung: Angabe | undefined) {
    this.gemeldetZu = this.karte.value();
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
    afterNextRender(() => this.stand().nativeElement.focus(), { injector: this.injector });
    this.karte.reload();
  }
}
