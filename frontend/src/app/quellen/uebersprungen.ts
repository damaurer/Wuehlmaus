import {
  Component,
  DestroyRef,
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
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Email = components['schemas']['Uebersprungen'];
type Absenderregel = components['schemas']['Absenderregel'];

/** So oft fragt die Seite nach, solange eine E-Mail eingelesen wird. */
const TAKT = 3_000;

const GRUENDE: Record<Email['grund'], Schluessel> = {
  KEIN_BELEG: 'uebersprungen.grund.keinBeleg',
  NEWSLETTER: 'uebersprungen.grund.newsletter',
  WERBUNG: 'uebersprungen.grund.werbung',
  ABSENDER: 'uebersprungen.grund.absender',
  ZU_GROSS: 'uebersprungen.grund.zuGross',
  NOTFALLMAPPE: 'uebersprungen.grund.notfallmappe',
  UNLESBAR: 'uebersprungen.grund.unlesbar',
};

/**
 * Welche E-Mails die Wühlmaus aus einem eigenen Postfach nicht eingelesen hat. In der Adresse stehen
 * `postfach` und `vor`, die Id der E-Mail, ab der es älter wird.
 */
@Component({
  selector: 'app-uebersprungen',
  imports: [Knopf, RouterLink, Seite],
  templateUrl: './uebersprungen.html',
  styleUrl: './uebersprungen.css',
})
export class Uebersprungen {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly zeitpunkt = this.texte.zeitpunkt;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly vor = computed(() => this.angaben().get('vor') ?? undefined);
  protected readonly postfaecher = lies('/api/postfaecher');
  /** Ohne Angabe das erste. */
  protected readonly postfach = computed(() => {
    const alle = this.postfaecher.hasValue() ? this.postfaecher.value().postfaecher : [];
    return (alle.find(({ id }) => id === this.angaben().get('postfach')) ?? alle.at(0))?.id;
  });

  protected readonly emails = lies('/api/postfaecher/{id}/uebersprungen', () => {
    const id = this.postfach();
    return id ? { pfad: { id }, suche: { vor: this.vor() } } : undefined;
  });
  protected readonly absender = lies('/api/postfaecher/{id}/absender', () => {
    const id = this.postfach();
    return id ? { pfad: { id } } : undefined;
  });
  private readonly regeln = computed(
    () => new Map(this.absender.hasValue() ? this.absender.value().map((r) => [r.adresse, r]) : []),
  );

  /** Bei welcher E-Mail gerade über den Absender entschieden wird. */
  protected readonly offen = signal('');
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');

  constructor() {
    const uhr = setInterval(() => {
      if (
        !this.emails.isLoading() &&
        this.emails.hasValue() &&
        this.emails.value().emails.some(({ wunsch }) => wunsch === 'OFFEN')
      ) {
        this.emails.reload();
      }
    }, TAKT);
    inject(DestroyRef).onDestroy(() => clearInterval(uhr));
  }

  protected readonly leer = computed((): Angabe | undefined => {
    if (this.postfaecher.hasValue() && !this.postfach()) {
      return angabe('uebersprungen.ohnePostfach');
    }
    if (!this.emails.hasValue()) {
      return this.emails.isLoading() || this.postfaecher.isLoading()
        ? angabe('suche.wirdGeladen')
        : undefined;
    }
    return this.emails.value().emails.length
      ? undefined
      : angabe(this.vor() ? 'uebersprungen.keineAelteren' : 'uebersprungen.keine');
  });

  protected betreff({ betreff }: Email) {
    return betreff ?? this.t('email.ohneBetreff');
  }

  protected grund({ grund }: Email) {
    return GRUENDE[grund];
  }

  protected regel({ adresse }: Email) {
    return adresse ? this.regeln().get(adresse) : undefined;
  }

  protected waehle(postfach: string) {
    this.meldung.set(undefined);
    void this.router.navigate([], { queryParams: { postfach } });
  }

  protected oeffne(id: string) {
    this.offen.update((bisher) => (bisher === id ? '' : id));
  }

  protected liesEin(email: Email) {
    return this.versuche(
      angabe('uebersprungen.angefordert', { betreff: this.betreff(email) }),
      (id) =>
        this.aenderung.sende('post', '/api/postfaecher/{id}/uebersprungen/{email}/einlesen', {
          pfad: { id, email: email.id },
        }),
    );
  }

  protected merke(adresse: string, einlesen: boolean) {
    return this.versuche(
      angabe(einlesen ? 'absender.gemerkt.einlesen' : 'absender.gemerkt.ueberspringen', {
        adresse,
      }),
      (id) =>
        this.aenderung.sende('put', '/api/postfaecher/{id}/absender', {
          pfad: { id },
          inhalt: { adresse, einlesen },
        }),
    );
  }

  protected vergiss({ id: regel, adresse }: Absenderregel) {
    return this.versuche(angabe('absender.vergessenFertig', { adresse }), (id) =>
      this.aenderung.sende('delete', '/api/postfaecher/{id}/absender/{regel}', {
        pfad: { id, regel },
      }),
    );
  }

  private async versuche(meldung: Angabe, vorgang: (postfach: string) => Promise<void>) {
    this.fehler.set(undefined);
    this.meldung.set(undefined);
    try {
      await vorgang(this.postfach()!);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
      return;
    }
    this.offen.set('');
    this.meldung.set(meldung);
    this.emails.reload();
    this.absender.reload();
    // Der Knopf verschwindet, und eine leere Meldung nimmt keinen Fokus an.
    afterNextRender(() => this.status().nativeElement.focus(), { injector: this.injector });
  }
}
