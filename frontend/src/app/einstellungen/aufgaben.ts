import {
  Component,
  DOCUMENT,
  type ElementRef,
  afterRenderEffect,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Eintrag = components['schemas']['GescheiterterAuftrag'];
type Gruppe = components['schemas']['Auftragsgruppe'];

const JE_TEIL = 50;
const NACHSEHEN = 3_000;

/** Was im Hintergrund endgültig gescheitert ist und was davon gerade noch einmal läuft, nur für den Verwalter. */
@Component({
  selector: 'app-aufgaben',
  imports: [Knopf, RouterLink, Seite],
  templateUrl: './aufgaben.html',
  styleUrl: './aufgaben.css',
})
export class Aufgaben {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly zeitpunkt = this.texte.zeitpunkt;
  private readonly aenderung = inject(Aenderung);

  protected readonly fehlertext = fehlertext;
  protected readonly teil = signal(1);
  protected readonly liste = lies('/api/auftraege/gescheitert', () => ({
    suche: { seite: this.teil() - 1 },
  }));
  protected readonly teile = computed(() =>
    this.liste.hasValue() ? Math.ceil(this.liste.value().gesamt / JE_TEIL) : 1,
  );
  /** Bei nur einer Aufgabe je Art genügt der Knopf in der Liste. */
  protected readonly mehrfache = computed(() =>
    this.liste.hasValue() ? this.liste.value().arten.filter(({ anzahl }) => anzahl > 1) : [],
  );

  /** Id der Aufgabe, bei der die Rückfrage steht. */
  protected readonly gefragt = signal('');
  protected readonly laeuft = signal(false);
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');
  private readonly rueckfrage = viewChild<ElementRef<HTMLElement>>('rueckfrage');

  constructor() {
    const dokument = inject(DOCUMENT);
    // Der angetippte Knopf ist dann weg.
    afterRenderEffect(() => this.rueckfrage()?.nativeElement.focus());
    effect((aufraeumen) => {
      const arbeitet =
        !this.liste.isLoading() &&
        this.liste.hasValue() &&
        this.liste.value().eintraege.some(({ lage }) => lage !== 'GESCHEITERT');
      if (!arbeitet) {
        return;
      }
      const uhr = setInterval(() => {
        if (!dokument.hidden) {
          this.liste.reload();
        }
      }, NACHSEHEN);
      aufraeumen(() => clearInterval(uhr));
    });
    effect(() => {
      // Der letzte Teil kann inzwischen leer sein.
      if (this.teil() > Math.max(1, this.teile())) {
        this.teil.set(Math.max(1, this.teile()));
      }
    });
  }

  protected stand({ lage, seit, versuche, naechster }: Eintrag): Angabe {
    const zeitpunkt = this.zeitpunkt(seit);
    switch (lage) {
      case 'GESCHEITERT':
        return angabe('auftrag.gescheitertAm', { zeitpunkt, versuche });
      case 'WARTET':
        return angabe('auftrag.lage.wartet', { zeitpunkt });
      case 'WARTET_AUF_LLM':
        return angabe('auftrag.lage.wartetAufLlm', { zeitpunkt });
      case 'LAEUFT':
        return angabe('auftrag.lage.laeuft', { zeitpunkt });
      case 'PAUSE':
        return angabe('auftrag.lage.pause', {
          zeitpunkt,
          versuche,
          naechster: naechster ? this.zeitpunkt(naechster) : '',
        });
    }
  }

  protected blaettere(schritt: number) {
    this.vergissMeldung();
    this.teil.update((teil) => teil + schritt);
    this.meldung().nativeElement.focus();
  }

  protected frage(id: string) {
    this.vergissMeldung();
    this.gefragt.set(id);
  }

  protected brichAb() {
    this.gefragt.set('');
    this.meldung().nativeElement.focus({ preventScroll: true });
  }

  protected wiederhole({ id }: Eintrag) {
    return this.fuehreAus(async () => {
      await this.aenderung.sende('post', '/api/auftraege/gescheitert/{id}/versuch', {
        pfad: { id },
      });
      return angabe('auftrag.wirdWiederholt', { anzahl: 1 });
    });
  }

  protected wiederholeAlle({ art }: Gruppe) {
    return this.fuehreAus(async () => {
      const { anzahl } = await this.aenderung.sende('post', '/api/auftraege/gescheitert/versuch', {
        suche: { art },
      });
      // Hat sie inzwischen schon jemand anderes angestoßen, zeigt es die Liste.
      return anzahl ? angabe('auftrag.wirdWiederholt', { anzahl }) : undefined;
    });
  }

  protected verwirf({ id, bezeichnung }: Eintrag) {
    return this.fuehreAus(async () => {
      await this.aenderung.sende('delete', '/api/auftraege/gescheitert/{id}', { pfad: { id } });
      return angabe('auftrag.verworfen', { bezeichnung });
    });
  }

  private vergissMeldung() {
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
  }

  private async fuehreAus(arbeit: () => Promise<Angabe | undefined>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.vergissMeldung();
    try {
      this.ergebnis.set(await arbeit());
      this.gefragt.set('');
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
      this.liste.reload();
      // Der angetippte Knopf verschwindet.
      this.meldung().nativeElement.focus();
    }
  }
}
