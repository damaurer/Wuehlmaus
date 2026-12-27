import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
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
import { Router, RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { EtikettLeser } from './etikett-leser';
import { ARTEN, type Ort, type Ortsart, nachEltern, vorschlagFuer } from './orte';
import { PapierregelnAbschnitt } from './papierregeln-abschnitt';

/** Wo im Haushalt Papier liegt: Räume, Schränke und Ordner anlegen und ändern. */
@Component({
  selector: 'app-ablageorte',
  imports: [
    Eingabe,
    EtikettLeser,
    Formular,
    Knopf,
    NgTemplateOutlet,
    PapierregelnAbschnitt,
    RouterLink,
    Seite,
  ],
  templateUrl: './ablageorte.html',
  styleUrl: './ablageorte.css',
})
export class Ablageorte {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);

  protected readonly orte = lies('/api/orte');
  protected readonly kinder = computed(() =>
    nachEltern(this.orte.hasValue() ? this.orte.value() : []),
  );
  protected readonly arten = Object.entries(ARTEN) as [Ortsart, Schluessel][];
  protected readonly vorschlagFuer = vorschlagFuer;

  /** Id des angetippten Orts. Nur bei ihm stehen Knöpfe, sonst wäre die Liste voll davon. */
  protected readonly gewaehlt = signal('');
  protected readonly formular = signal<'' | 'oben' | 'darin' | 'aendern'>('');
  /** Warum das Entfernen noch eine Bestätigung braucht. */
  protected readonly rueckfrage = signal<Angabe | undefined>(undefined);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');

  protected readonly scannt = signal(false);

  protected scanne() {
    this.scannt.update((scannt) => !scannt);
  }

  protected oeffneInhalt(nummer: number) {
    void this.router.navigate(['/ablageorte', nummer]);
  }

  protected artname({ art }: Ort) {
    return ARTEN[art];
  }

  protected waehle({ id }: Ort) {
    this.schliesse();
    this.gewaehlt.update((bisher) => (bisher === id ? '' : id));
  }

  protected oeffne(formular: 'oben' | 'darin' | 'aendern') {
    const offen = this.formular() === formular;
    this.schliesse();
    if (formular === 'oben') {
      this.gewaehlt.set('');
    }
    this.formular.set(offen ? '' : formular);
  }

  protected legeAn(eltern?: Ort) {
    return async ({ name, art }: Record<string, string>) => {
      await this.aenderung.sende('post', '/api/orte', {
        inhalt: { elternId: eltern?.id, name, art: art as Ortsart },
      });
      this.fertig(angabe('ort.angelegt', { name }));
    };
  }

  protected speichere({ id }: Ort) {
    return async ({ name, art }: Record<string, string>) => {
      await this.aenderung.sende('put', '/api/orte/{id}', {
        pfad: { id },
        inhalt: { name, art: art as Ortsart },
      });
      this.fertig(angabe('ort.geaendert', { name }));
    };
  }

  protected async entferne({ id, name }: Ort, bestaetigt = false) {
    this.schliesse();
    try {
      await this.aenderung.sende('post', '/api/orte/{id}/entfernung', {
        pfad: { id },
        inhalt: { bestaetigt },
      });
      this.fertig(angabe('ort.entfernt', { name }));
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 409) {
        this.rueckfrage.set(fehlertext(fehler));
      } else {
        this.zeige(fehlertext(fehler));
      }
    }
  }

  protected schliesse() {
    this.formular.set('');
    this.rueckfrage.set(undefined);
    this.meldung.set(undefined);
  }

  /** Der Ort bleibt gewählt, denn oft kommt gleich noch etwas hinein. */
  private fertig(meldung: Angabe) {
    this.schliesse();
    this.zeige(meldung);
    this.orte.reload();
  }

  /** Mit dem Fokus, denn der Knopf verschwindet oft. */
  private zeige(meldung: Angabe) {
    this.meldung.set(meldung);
    afterNextRender(() => this.status().nativeElement.focus(), { injector: this.injector });
  }
}
