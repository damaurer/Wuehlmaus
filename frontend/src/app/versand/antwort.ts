import { HttpErrorResponse } from '@angular/common/http';
import { Location } from '@angular/common';
import {
  Component,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
  untracked,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Zwischenablage } from '../bausteine/zwischenablage';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import type { Schluessel } from '../../sprachen/sprachen';
import { type Anhang, Versandfelder, versandangaben } from './versandfelder';

type Entwurf = components['schemas']['Entwurf'];
type Fremdsatz = components['schemas']['Fremdsatz'];

const HERKUNFT: Record<Fremdsatz['herkunft'], Schluessel> = {
  DOKUMENT: 'antwort.ergaenzt.dokument',
  ANGABEN: 'antwort.ergaenzt.angaben',
  E_MAIL: 'antwort.ergaenzt.email',
  FREI: 'antwort.ergaenzt.frei',
};

/** So oft fragt die Seite nach, solange der Entwurf entsteht. */
const TAKT = 1_000;

/** Beantwortet eine E-Mail. Den Entwurf kann ein LLM schreiben, danach öffnet sich die Vorschau wie bei jeder anderen. */
@Component({
  selector: 'app-antwort',
  imports: [Formular, Knopf, RouterLink, Seite, Versandfelder],
  templateUrl: './antwort.html',
  styleUrls: ['./versandkarte.css', './antwort.css'],
})
export class Antwort {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly fehlertext = fehlertext;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly ort = inject(Location);
  private readonly zwischenablage = inject(Zwischenablage);
  private readonly fragen = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });
  private readonly email = computed(() => this.fragen().get('email') ?? '');

  protected readonly vorlage = lies('/api/emails/{id}/antwort', () => ({
    pfad: { id: this.email() },
  }));
  protected readonly fehlt = computed(() => {
    const fehler = this.vorlage.error();
    return fehler instanceof HttpErrorResponse && [400, 404].includes(fehler.status);
  });

  /** Kommt aus dem Chat. In der Adresse stünde er auch im Verlauf des Browsers und im Protokoll des Servers. */
  protected readonly auftrag = signal('');
  protected readonly text = signal('');
  protected readonly anhaenge = signal<readonly Anhang[]>([]);
  private readonly ergaenzungen = signal<readonly Fremdsatz[]>([]);
  /** Was die Person im Text geändert hat, ist jetzt ihr eigener Satz. */
  protected readonly nochDrin = computed(() =>
    this.ergaenzungen().filter(({ satz }) => this.text().includes(satz)),
  );

  private readonly beginnt = signal(false);
  protected readonly laeuft = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly kopiert = linkedSignal<string, Angabe | undefined>({
    source: this.text,
    computation: () => undefined,
  });
  private readonly entwurf = lies('/api/emails/{id}/entwurf', () =>
    this.laeuft() ? { pfad: { id: this.email() } } : undefined,
  );

  constructor() {
    // Neben der Seite kann der Chat offen sein und zu einer anderen Antwort führen.
    effect(() => {
      this.fragen();
      untracked(() => {
        this.auftrag.set(auftragAus(this.ort.getState()));
        this.text.set('');
        this.anhaenge.set([]);
        this.ergaenzungen.set([]);
        this.laeuft.set(false);
        this.meldung.set(undefined);
        this.fehler.set(undefined);
        this.beginnt.set(!!this.auftrag());
      });
    });
    // Wer im Chat schon gesagt hat, was hineinsoll, muss das hier nicht noch einmal bestätigen.
    effect(() => {
      if (this.beginnt() && this.vorlage.hasValue()) {
        const { entwurfHinweis } = this.vorlage.value();
        untracked(() => {
          this.beginnt.set(false);
          if (!entwurfHinweis) {
            void this.entwirf();
          }
        });
      }
    });
    effect((aufraeumen) => {
      if (this.entwurf.hasValue()) {
        const stand = this.entwurf.value();
        if (stand.zustand === 'LAEUFT') {
          const warten = setTimeout(() => this.entwurf.reload(), TAKT);
          aufraeumen(() => clearTimeout(warten));
        } else {
          untracked(() => this.uebernimm(stand));
        }
      } else if (this.entwurf.error()) {
        untracked(() => this.scheitere(angabe('antwort.entwurf.gescheitert')));
      }
    });
  }

  protected async entwirf() {
    const auftrag = this.auftrag().trim();
    if (this.laeuft()) {
      return;
    }
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    if (!auftrag) {
      this.fehler.set(angabe('antwort.fehler.auftrag', { hoechstens: 1000 }));
      return;
    }
    try {
      const stand = await this.aenderung.sende('post', '/api/emails/{id}/entwurf', {
        pfad: { id: this.email() },
        inhalt: { auftrag },
      });
      if (stand.zustand === 'LAEUFT') {
        this.laeuft.set(true);
        this.meldung.set(angabe('antwort.entwurf.laeuft'));
      } else {
        this.uebernimm(stand);
      }
    } catch (fehler) {
      this.scheitere(fehlertext(fehler));
    }
  }

  private uebernimm({ zustand, text, ergaenzungen, hinweis }: Entwurf) {
    if (zustand === 'GESCHEITERT') {
      this.scheitere(hinweis ?? angabe('antwort.entwurf.gescheitert'));
      return;
    }
    this.laeuft.set(false);
    this.text.set(text);
    this.ergaenzungen.set(ergaenzungen);
    this.meldung.set(angabe('antwort.entwurf.fertig'));
    this.fehler.set(hinweis);
  }

  private scheitere(grund: Angabe) {
    this.laeuft.set(false);
    this.meldung.set(undefined);
    this.fehler.set(grund);
  }

  protected herkunft({ herkunft, dokument }: Fremdsatz) {
    return this.t(HERKUNFT[herkunft], { nummer: dokument ?? 0 });
  }

  protected async kopiere() {
    const ging = await this.zwischenablage.kopiere(this.text());
    this.kopiert.set(angabe(ging ? 'antwort.kopiert' : 'antwort.kopieren.gescheitert'));
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    const { id } = await this.aenderung.sende('post', '/api/versand', {
      inhalt: {
        ...versandangaben(werte, this.anhaenge()),
        antwortAuf: this.email(),
        ergaenzt: this.nochDrin().map(({ satz }) => satz),
      },
    });
    await this.router.navigate(['/versand', id]);
  };
}

function auftragAus(stand: unknown): string {
  const auftrag = (stand as { auftrag?: unknown } | null)?.auftrag;
  return typeof auftrag === 'string' ? auftrag : '';
}
