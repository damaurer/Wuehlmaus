import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Ausschnitt } from '../dokumente/ausschnitt';
import { besitzerVon, kurzbeschreibung } from '../dokumente/besitzer';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { Vertragsfelder } from './vertragsfelder';
import {
  FELDER,
  type Feld,
  type Vertrag,
  fehltText,
  fristText,
  handangaben,
  kostenText,
  lage,
} from './vertragstexte';

type Herkunft = components['schemas']['Herkunft'];
type Zugehoerig = components['schemas']['Zugehoerig'];

/** Ein Vertrag mit allen Angaben, woher sie kommen, und den Dokumenten, die dazugehören. */
@Component({
  selector: 'app-vertrag',
  imports: [Ausschnitt, Formular, Knopf, RouterLink, Seite, Vertragsfelder],
  templateUrl: './vertrag.html',
  styleUrls: ['./ueberblick.css', './vertraege.css', './vertrag.css'],
})
export class Vertragsseite {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly pfad = toSignal(inject(ActivatedRoute).paramMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly nummer = computed(() => {
    const nummer = this.pfad().get('nummer') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });
  protected readonly einzelheiten = lies('/api/vertraege/{nummer}', () => {
    const nummer = this.nummer();
    return nummer === undefined ? undefined : { pfad: { nummer } };
  });
  protected readonly fehlt = computed(() => {
    const fehler = this.einzelheiten.error();
    return (
      this.nummer() === undefined || (fehler instanceof HttpErrorResponse && fehler.status === 404)
    );
  });
  protected readonly titel = computed(() =>
    this.einzelheiten.hasValue()
      ? this.einzelheiten.value().vertrag.name
      : this.t('vertrag.vertrag'),
  );

  protected readonly kuendbar = computed(
    () =>
      this.einzelheiten.hasValue() &&
      ['LAEUFT', 'ENDET'].includes(this.einzelheiten.value().vertrag.zustand),
  );

  protected readonly bearbeitet = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  /** Gerade entfernt. Es lässt sich gleich wieder zuordnen. */
  protected readonly entfernt = signal<number | undefined>(undefined);
  private readonly laeuft = signal(false);
  private readonly stand = viewChild.required<ElementRef<HTMLElement>>('stand');

  protected readonly lage = computed(() =>
    this.einzelheiten.hasValue() ? lage(this.einzelheiten.value().vertrag, this.texte) : ['', ''],
  );

  protected readonly zeilen = computed(() => {
    if (!this.einzelheiten.hasValue()) {
      return [];
    }
    const { vertrag, herkunft } = this.einzelheiten.value();
    const felder: Feld[] = ['KOSTEN', 'EINNAHME', 'BEGINN', 'LAUFZEIT', 'VERLAENGERUNG', 'FRIST'];
    const gezeigt: Feld[] = [...felder, 'KUENDIGUNGSTAG', 'ENDE'];
    return gezeigt
      .map((feld) => ({
        feld,
        name: FELDER[feld],
        wert: this.wert(feld, vertrag),
        fehlt: vertrag.fehlt.includes(feld),
        herkunft: herkunft.find((eine) => eine.feld === feld),
      }))
      .filter(({ wert, fehlt, herkunft }) => wert || fehlt || herkunft);
  });

  private wert(feld: Feld, vertrag: Vertrag) {
    const { t, kalendertag } = this.texte;
    const { kosten, einnahme, beginn, laufzeit, verlaengerung, frist, ende } = vertrag;
    switch (feld) {
      case 'KOSTEN':
        return kosten && kostenText(kosten, this.texte);
      case 'EINNAHME':
        return einnahme && kostenText(einnahme, this.texte);
      case 'BEGINN':
        return beginn && kalendertag(beginn);
      case 'LAUFZEIT':
        return laufzeit === undefined ? undefined : t('vertrag.monate', { anzahl: laufzeit });
      case 'VERLAENGERUNG':
        return verlaengerung === undefined
          ? undefined
          : t('vertrag.monate', { anzahl: verlaengerung });
      case 'FRIST':
        return frist && fristText(frist, this.texte);
      case 'ENDE':
        return ende && kalendertag(ende);
      default:
        return undefined;
    }
  }

  protected fehltText(vertrag: Vertrag) {
    return fehltText(vertrag, this.texte);
  }

  protected wem({ dokument }: Vertrag) {
    const wer = besitzerVon(dokument, this.texte);
    return dokument.absender ? `${dokument.absender} · ${wer}` : wer;
  }

  protected beschreibung({ dokument, art }: Zugehoerig) {
    const kurz = kurzbeschreibung(dokument, this.texte);
    return art ? `${art} · ${kurz}` : kurz;
  }

  protected quelle({ dokument, seite }: Herkunft) {
    const titel = this.einzelheiten
      .value()
      ?.dokumente.find((eines) => eines.dokument.nummer === dokument)?.dokument.titel;
    return this.t('vertrag.ausDokument', { titel: titel ?? '', seite: seite ?? 1 });
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    await this.aenderung.sende('put', '/api/vertraege/{nummer}/angaben', {
      pfad: { nummer: this.nummer()! },
      inhalt: handangaben(werte),
    });
    this.bearbeitet.set(false);
    this.melde(angabe('allgemein.gespeichert'));
  };

  protected async setzeFrist(alsFrist: boolean) {
    await this.versuche(async () => {
      await this.aenderung.sende('put', '/api/vertraege/{nummer}/frist', {
        pfad: { nummer: this.nummer()! },
        inhalt: { alsFrist },
      });
      this.melde(
        angabe(alsFrist ? 'vertrag.alsFrist.gespeichert' : 'vertrag.keineFrist.gespeichert'),
      );
    });
  }

  protected async entferne({ dokument, haupt }: Zugehoerig) {
    await this.versuche(async () => {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/vertrag', {
        pfad: { nummer: dokument.nummer },
        inhalt: { zuordnung: 'KEINER' },
      });
      // Am Hauptdokument hing der Vertrag. Bleiben andere, steht er in der Liste jetzt unter einem davon.
      if (haupt || dokument.nummer === this.nummer()) {
        await this.router.navigate(['/ueberblick/vertraege']);
        return;
      }
      this.melde(angabe('vertrag.entfernt', { titel: dokument.titel }));
      this.entfernt.set(dokument.nummer);
    });
  }

  protected async nimmWiederAuf(nummer: number) {
    await this.versuche(async () => {
      await this.aenderung.sende('put', '/api/dokumente/{nummer}/vertrag', {
        pfad: { nummer },
        inhalt: { zuordnung: 'MIT', vertrag: this.nummer()! },
      });
      this.melde(angabe('allgemein.gespeichert'));
    });
  }

  private async versuche(aktion: () => Promise<void>) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set(undefined);
    try {
      await aktion();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }

  private melde(meldung: Angabe) {
    this.entfernt.set(undefined);
    this.meldung.set(meldung);
    // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
    this.stand().nativeElement.focus();
    this.einzelheiten.reload();
  }
}
