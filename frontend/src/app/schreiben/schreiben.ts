import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Druckseiten } from '../bausteine/druckseiten';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Symbolbild } from '../bausteine/symbol';
import { Fassungsliste } from '../dokumente/fassungsliste';
import { FormularSeitenbild } from '../dokumente/formular-seitenbild';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { SCHREIBEN, artAus } from './arten';
import { Brieffeld, FELDER } from './brieffeld';

/** Eine Kündigung, Reklamation oder Änderungsmitteilung prüfen, ändern und fertigstellen. Hier geht nichts hinaus. */
@Component({
  selector: 'app-schreiben',
  imports: [
    Brieffeld,
    Druckseiten,
    Fassungsliste,
    FormularSeitenbild,
    Knopf,
    RouterLink,
    Seite,
    Symbolbild,
  ],
  templateUrl: './schreiben.html',
  styleUrls: ['../dokumente/einordnung-abschnitt.css', './schreiben.css'],
})
export class Schreiben {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly fehlertext = fehlertext;
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);
  private readonly pfad = toSignal(inject(ActivatedRoute).paramMap, { requireSync: true });

  protected readonly nummer = computed(() => Number(this.pfad().get('nummer')) || 0);
  protected readonly art = computed(() => artAus(this.pfad().get('art')));
  protected readonly gelesen = lies('/api/dokumente/{nummer}/schreiben/{art}', () => {
    const art = this.art();
    return art && { pfad: { nummer: this.nummer(), art } };
  });
  protected readonly ansicht = computed(() =>
    this.gelesen.hasValue() ? this.gelesen.value() : undefined,
  );
  protected readonly titel = computed(() => {
    const art = this.art();
    const name = this.t(art ? SCHREIBEN[art].name : 'schreiben.titel');
    const worum = this.ansicht()?.worum;
    return worum ? this.t('schreiben.titelMit', { art: name, worum }) : name;
  });

  /** Solange etwas fehlt oder eine E-Mail damit wartet, gibt es nichts zu drucken und abzulegen. */
  protected readonly fertig = computed(
    () => !!this.ansicht() && !this.ansicht()!.fehlt.length && !this.ansicht()!.email,
  );
  protected readonly fehlende = computed(() =>
    this.texte.aufzaehlung(
      (this.ansicht()?.fehlt ?? []).map((feld) =>
        this.t(feld === 'NEUE_ANSCHRIFT' ? 'schreiben.feld.neueAngabe' : FELDER[feld]),
      ),
    ),
  );
  protected readonly geaendert = computed(
    () => !!this.ansicht()?.angaben.some(({ geaendert }) => geaendert),
  );
  protected readonly unterschrieben = computed(
    () => !!this.ansicht()?.angaben.some(({ feld, wert }) => feld === 'UNTERSCHRIFT' && wert),
  );
  /** Dann ist Drucken der naheliegende Weg. */
  protected readonly papier = computed(() =>
    ['EINSCHREIBEN', 'SCHRIFTFORM', 'SCHRIFTLICH'].includes(this.ansicht()?.form?.vorgabe ?? ''),
  );

  private readonly gewaehlteSeite = linkedSignal({ source: this.pfad, computation: () => 1 });
  /** Mit weniger Text hat der Brief vielleicht auch weniger Seiten. */
  protected readonly seite = computed(() =>
    Math.min(this.gewaehlteSeite(), this.ansicht()?.seiten ?? 1),
  );
  protected readonly adresse = computed(
    () => `/api/dokumente/${this.nummer()}/schreiben/${this.art()}`,
  );

  private readonly druckseiten = viewChild.required(Druckseiten);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  protected readonly laeuft = signal(false);
  private readonly gemeldet = viewChild.required<ElementRef<HTMLElement>>('gemeldet');

  protected bild(seite: number) {
    return `${this.adresse()}/seiten/${seite}/bild?ngsw-bypass`;
  }

  protected blaettere(schritt: number) {
    this.gewaehlteSeite.set(this.seite() + schritt);
  }

  protected drucke() {
    this.fehler.set(undefined);
    this.druckseiten().drucke(
      Array.from({ length: this.ansicht()!.seiten }, (_, i) => `${this.bild(i + 1)}&druck=true`),
    );
  }

  protected druckGescheitert() {
    this.fehler.set(angabe('formular.bildFehlt'));
  }

  protected legeAb() {
    const unterschrieben = this.unterschrieben();
    return this.sende(
      () =>
        this.aenderung.sende('post', '/api/dokumente/{nummer}/schreiben/{art}/ablage', this.ort()),
      angabe(
        unterschrieben
          ? 'schreiben.gemeldet.unterschriebenAbgelegt'
          : 'schreiben.gemeldet.abgelegt',
      ),
    );
  }

  protected beginneNeu() {
    return this.sende(
      () =>
        this.aenderung.sende(
          'delete',
          '/api/dokumente/{nummer}/schreiben/{art}/felder',
          this.ort(),
        ),
      angabe('schreiben.gemeldet.vonVorn'),
    );
  }

  /** Danach lässt sich das Schreiben wieder ändern. */
  protected verwirfEmail(id: string) {
    return this.sende(
      () => this.aenderung.sende('delete', '/api/versand/{id}', { pfad: { id } }),
      angabe('schreiben.gemeldet.emailVerworfen'),
    );
  }

  private ort() {
    return { pfad: { nummer: this.nummer(), art: this.art()! } };
  }

  private async sende(aufruf: () => Promise<unknown>, meldung: Angabe) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.meldung.set(undefined);
    this.fehler.set(undefined);
    try {
      await aufruf();
      this.neu(meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  /** Der Knopf, der gerade den Fokus hatte, verschwindet oft. Leer nimmt die Meldung keinen an. */
  protected neu(meldung: Angabe) {
    this.gelesen.reload();
    this.meldung.set(meldung);
    afterNextRender(() => this.gemeldet().nativeElement.focus(), { injector: this.injector });
  }
}
