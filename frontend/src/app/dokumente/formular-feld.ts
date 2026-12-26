import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { feldname } from './formular-feldname';

export type Feld = components['schemas']['Feldansicht'];
export type Unterschriftslage = components['schemas']['Formularansicht']['unterschrift'];

const GRUENDE: Record<NonNullable<Feld['grund']>, Schluessel> = {
  ENTSCHEIDUNG: 'formular.grund.entscheidung',
  UNTERSCHRIFT: 'formular.grund.unterschrift',
  UNBEKANNT: 'formular.grund.unbekannt',
  FEHLT: 'formular.grund.fehlt',
  NAME_UNKLAR: 'formular.grund.nameUnklar',
  PASST_NICHT: 'formular.grund.passtNicht',
  GELEERT: 'formular.grund.geleert',
};

/** So viel nimmt das Backend auch ohne Grenze im Formular. */
const ZEICHEN_HOECHSTENS = 2000;

/** Ein Feld eines Formulars: was drinsteht, woher es kommt, und was die Person daraus macht. */
@Component({
  selector: 'app-formular-feld',
  imports: [Eingabe, Formular, Knopf, RouterLink],
  templateUrl: './formular-feld.html',
  styleUrls: ['./einordnung-abschnitt.css', './formular-feld.css'],
})
export class FormularFeld {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly kalendertag = this.texte.kalendertag;
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);

  readonly nummer = input.required<number>();
  readonly feld = input.required<Feld>();
  /** Stand derselbe Hinweis schon bei einem anderen Feld, fehlt er hier. */
  readonly hinweis = input<string>();
  readonly gezeigt = input(false);
  readonly zeigbar = input(false);
  readonly zeigen = output();
  /** Das Feld ist jetzt offen. */
  readonly bearbeitet = output();
  /** Es ist gespeichert. */
  readonly geaendert = output();

  /** Ob die Person eine hinterlegt hat. Fehlt, wenn sich das Formular nicht an sie richtet. */
  readonly unterschrift = input<Unterschriftslage>();

  /** Nur bei Scans und Fotos liegt ein Feld dort, wo die Person es haben will. */
  readonly schiebbar = input(false);
  readonly verschieben = output();
  readonly zuruecklegen = output();

  protected readonly name = computed(() => feldname(this.feld(), this.t));
  protected readonly grund = computed(() => {
    const grund = this.feld().eigenes ? undefined : this.feld().grund;
    return grund && GRUENDE[grund];
  });
  protected readonly hoechstens = computed(() => this.feld().laenge ?? ZEICHEN_HOECHSTENS);
  protected readonly offen = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  /** Steht am Feld, damit am Handy niemand an den Anfang der Seite springt. */
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly gemeldet = viewChild.required<ElementRef<HTMLElement>>('gemeldet');

  /** Für `app-formular`, das Fehler selbst zeigt. */
  protected readonly speichere = ({ wert }: Record<string, string>) => this.sende(wert);

  protected oeffne() {
    this.meldung.set(undefined);
    this.offen.set(true);
    this.bearbeitet.emit();
  }

  /** Hat das Feld noch keinen Platz auf dem Blatt, sucht die Person ihn erst aus. */
  protected unterschreibe() {
    if (this.feld().lage) {
      void this.setze(
        this.feld().vorschlag ? undefined : 'x',
        angabe('formular.gemeldet.unterschrieben'),
      );
    } else {
      this.verschieben.emit();
    }
  }

  protected entferneUnterschrift() {
    if (this.feld().eigenes) {
      this.zuruecklegen.emit();
    } else {
      void this.setze('', angabe('formular.gemeldet.unterschriftEntfernt'));
    }
  }

  /** @param wert `undefined`, damit wieder der Vorschlag gilt */
  protected async setze(wert: string | undefined, meldung?: Angabe) {
    this.fehler.set(undefined);
    try {
      await this.sende(wert, meldung);
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }

  /** Klappt es nicht, zeigt das Kästchen wieder, was gilt. */
  protected async kreuzeAn(kasten: HTMLInputElement) {
    await this.setze(kasten.checked ? 'x' : '');
    if (this.fehler()) {
      kasten.checked = !!this.feld().wert;
    }
  }

  protected async waehle(auswahl: HTMLSelectElement) {
    await this.setze(auswahl.value);
    if (this.fehler()) {
      auswahl.value = this.feld().wert?.wert ?? '';
    }
  }

  private async sende(wert: string | undefined, meldung?: Angabe) {
    const stimmt = wert !== undefined && wert === this.feld().wert?.wert;
    await this.aenderung.sende('put', '/api/dokumente/{nummer}/formular/felder/{nr}', {
      pfad: { nummer: this.nummer(), nr: this.feld().nr },
      inhalt: { wert },
    });
    this.offen.set(false);
    this.meldung.set(
      meldung ??
        angabe(
          stimmt
            ? 'formular.gemeldet.stimmt'
            : wert === undefined
              ? 'formular.gemeldet.zurueck'
              : 'formular.gemeldet.geaendert',
          { feld: this.name() },
        ),
    );
    // Der Knopf, der gerade den Fokus hatte, verschwindet meistens.
    afterNextRender(() => this.gemeldet().nativeElement.focus(), { injector: this.injector });
    this.geaendert.emit();
  }
}
