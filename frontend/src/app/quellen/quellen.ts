import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  DOCUMENT,
  DestroyRef,
  type ElementRef,
  Injector,
  afterNextRender,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Quellordner } from './quellordner';

type Quelle = components['schemas']['Quelle'];
type NeueQuelle = components['schemas']['NeueQuelle'];

const TAKT = 20_000;

const FESTE: Partial<Record<Quelle['art'], Schluessel>> = {
  EINGANG: 'dokument.quelle.eingang',
  BESTAND: 'dokument.quelle.bestand',
};

/** Woher Dokumente kommen und ob dort alles läuft. Einrichten kann es nur der Verwalter. */
@Component({
  selector: 'app-quellen',
  imports: [Eingabe, Formular, Knopf, NgTemplateOutlet, Quellordner, RouterLink, Seite],
  templateUrl: './quellen.html',
  styleUrl: './quellen.css',
})
export class Quellen {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly zeitpunkt = this.texte.zeitpunkt;
  protected readonly anmeldung = inject(Anmeldung);
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);
  private readonly dokument = inject(DOCUMENT);

  protected readonly quellen = lies('/api/quellen');
  protected readonly personen = lies('/api/personen/namen');

  /** Welches Formular offen ist: die Id einer Quelle oder `neu`. */
  protected readonly offen = signal('');
  protected readonly art = signal<NeueQuelle['art']>('EINGANGSORDNER');
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');

  constructor() {
    const frageNach = () => {
      if (!this.dokument.hidden && !this.quellen.isLoading()) {
        this.quellen.reload();
      }
    };
    const uhr = setInterval(frageNach, TAKT);
    this.dokument.addEventListener('visibilitychange', frageNach);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(uhr);
      this.dokument.removeEventListener('visibilitychange', frageNach);
    });
  }

  protected istVerwalter() {
    return this.anmeldung.person()?.rolle === 'VERWALTER';
  }

  protected name({ art, name }: Quelle) {
    const fest = FESTE[art];
    return fest ? this.t(fest) : name;
  }

  protected istFest({ art }: Quelle) {
    return !!FESTE[art];
  }

  protected zustand({ aktiv, problem }: Quelle): Schluessel {
    return !aktiv ? 'quellen.ab' : problem ? 'quellen.gestoert' : 'quellen.an';
  }

  protected ort({ art, pfad }: Quelle): Angabe {
    if (art === 'EINGANGSORDNER') {
      return angabe('quellen.inDerAblage', { pfad: pfad ?? '' });
    }
    return pfad ? angabe('quellen.eingehaengt', { pfad }) : angabe('quellen.eingehaengt.oben');
  }

  protected gehoert({ besitz, person }: Quelle): Angabe {
    return besitz === 'PERSON'
      ? angabe('quellen.gehoert.person', { name: person?.name ?? '' })
      : besitz === 'GEMEINSAM'
        ? angabe('quellen.gehoert.gemeinsam')
        : angabe('quellen.gehoert.inhalt');
  }

  protected oeffne(formular: string) {
    this.meldung.set(undefined);
    this.art.set('EINGANGSORDNER');
    this.offen.update((bisher) => (bisher === formular ? '' : formular));
  }

  protected async schalte(quelle: Quelle, schalter: HTMLInputElement) {
    const aktiv = schalter.checked;
    const name = this.name(quelle);
    try {
      await this.aenderung.sende('put', '/api/quellen/{id}/aktiv', {
        pfad: { id: quelle.id },
        inhalt: { aktiv },
      });
      // Ohne den Fokus: Der Schalter bleibt stehen und sagt selbst, wie er jetzt steht.
      this.meldung.set(
        aktiv
          ? angabe('quellen.eingeschaltet', { name })
          : angabe('quellen.abgeschaltet', { name }),
      );
    } catch (fehler) {
      schalter.checked = quelle.aktiv;
      this.meldung.set(fehlertext(fehler));
    }
    this.quellen.reload();
  }

  protected readonly legeAn = async ({ name, pfad, besitz }: Record<string, string>) => {
    const art = this.art();
    await this.aenderung.sende('post', '/api/quellen', {
      inhalt: { art, name, ...(art === 'ORDNER' && { pfad }), ...besitzAus(besitz) },
    });
    this.fertig(angabe('quellen.angelegt', { name }));
  };

  protected speichere({ id }: Quelle) {
    return async ({ name, besitz }: Record<string, string>) => {
      await this.aenderung.sende('put', '/api/quellen/{id}', {
        pfad: { id },
        inhalt: { name, ...besitzAus(besitz) },
      });
      this.fertig(angabe('quellen.geaendert', { name }));
    };
  }

  /** Mit dem Fokus, denn das Formular verschwindet samt dem Knopf. */
  private fertig(meldung: Angabe) {
    this.offen.set('');
    this.meldung.set(meldung);
    this.quellen.reload();
    // Leer ist sie ausgeblendet und nimmt keinen Fokus an.
    afterNextRender(() => this.status().nativeElement.focus(), { injector: this.injector });
  }
}

/** Die Auswahl nennt entweder die Art oder die Id einer Person. */
function besitzAus(wahl: string): Pick<NeueQuelle, 'besitz' | 'person'> {
  return wahl === 'INHALT' || wahl === 'GEMEINSAM'
    ? { besitz: wahl }
    : { besitz: 'PERSON', person: wahl };
}
