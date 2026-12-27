import { Component, computed, inject, linkedSignal, signal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { AngabenFormular } from './angaben-formular';
import { besitzerVon } from './besitzer';
import { BeschraenkungAbschnitt } from './beschraenkung-abschnitt';
import { Betrachter } from './betrachter';
import { Faktkarte } from './faktkarte';
import { EinordnungAbschnitt } from './einordnung-abschnitt';
import { EmailAbschnitt } from './email-abschnitt';
import { LoeschAbschnitt } from './loesch-abschnitt';
import { NotizAbschnitt } from './notiz-abschnitt';
import { OriginalAbschnitt } from './original-abschnitt';
import { Rechnungsabgleich } from './rechnungsabgleich';
import { SCHREIBEN } from '../schreiben/arten';
import { SchreibenAbschnitt } from '../schreiben/schreiben-abschnitt';
import { Texte, angabe } from '../sprache/texte';
import { Umzuege } from './umzuege';
import { FormularAbschnitt } from './formular-abschnitt';
import { KontoexportAbschnitt } from './kontoexport-abschnitt';
import { NotfallAbschnitt } from './notfall-abschnitt';
import { KaufAbschnitt } from './kauf-abschnitt';
import { SteuerAbschnitt } from './steuer-abschnitt';
import { VergleichAbschnitt } from './vergleich-abschnitt';
import { VertragAbschnitt } from './vertrag-abschnitt';
import { VersandAbschnitt } from '../versand/versand-abschnitt';
import { Verlaufsliste, type Verlaufszeile } from './verlaufsliste';

type Quellenart = components['schemas']['Eingang']['quelle'];

const QUELLEN: Record<Quellenart, Schluessel> = {
  BESTAND: 'dokument.quelle.bestand',
  ORDNER: 'dokument.quelle.ordner',
  EINGANG: 'dokument.quelle.eingang',
  EINGANGSORDNER: 'dokument.quelle.ordner',
  POSTFACH: 'dokument.quelle.postfach',
  HOCHGELADEN: 'dokument.quelle.hochgeladen',
};

/** Überwachte Ordner haben einen eigenen Namen. Die Adresse eines Postfachs erfährt nur, wem es gehört. */
function herkunft({ quelle, name }: components['schemas']['Eingang']) {
  if (name && quelle === 'POSTFACH') {
    return angabe('dokument.quelle.postfachName', { name });
  }
  return name && (quelle === 'ORDNER' || quelle === 'EINGANGSORDNER')
    ? angabe('dokument.quelle.name', { name })
    : angabe(QUELLEN[quelle]);
}

const UNLESBAR: Record<
  Exclude<components['schemas']['Inhalt']['ergebnis'], 'GELESEN' | undefined>,
  Schluessel
> = {
  PASSWORT: 'dokument.unlesbar.passwort',
  BESCHAEDIGT: 'dokument.unlesbar.beschaedigt',
  UNBEKANNT: 'dokument.unlesbar.unbekannt',
  ZU_GROSS: 'dokument.unlesbar.zuGross',
  ABGEBROCHEN: 'dokument.unlesbar.abgebrochen',
};

/** Ein Kontoauszug hat Dutzende, die übrigen gibt es auf Wunsch. */
const FAKTEN_ZUERST = 6;

/** Ein Dokument mit Betrachter, Ort, Herkunft und Verlauf. */
@Component({
  selector: 'app-dokument',
  imports: [
    AngabenFormular,
    BeschraenkungAbschnitt,
    Betrachter,
    EinordnungAbschnitt,
    EmailAbschnitt,
    Faktkarte,
    Knopf,
    LoeschAbschnitt,
    NotizAbschnitt,
    OriginalAbschnitt,
    Rechnungsabgleich,
    RouterLink,
    SchreibenAbschnitt,
    Seite,
    Umzuege,
    Verlaufsliste,
    FormularAbschnitt,
    KontoexportAbschnitt,
    VersandAbschnitt,
    NotfallAbschnitt,
    KaufAbschnitt,
    SteuerAbschnitt,
    VergleichAbschnitt,
    VertragAbschnitt,
  ],
  templateUrl: './dokument.html',
  styleUrl: './dokument.css',
})
export class Dokumentseite {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly groesse = this.texte.groesse;
  private readonly weg = inject(ActivatedRoute);
  private readonly pfad = toSignal(this.weg.paramMap, { requireSync: true });
  private readonly angaben = toSignal(this.weg.queryParamMap, { requireSync: true });

  protected readonly herkunft = herkunft;
  protected readonly schreiben = SCHREIBEN;
  protected readonly fehlertext = fehlertext;
  protected readonly teile = this.texte.teile;
  protected readonly aufzaehlung = this.texte.aufzaehlung;
  protected readonly kalendertag = this.texte.kalendertag;
  /** Bei einer Adresse ohne Nummer gibt es nichts zu laden. */
  protected readonly nummer = computed(() => {
    const nummer = this.pfad().get('nummer') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });
  protected readonly frage = computed(() => this.angaben().get('frage') ?? '');
  protected readonly wer = computed(() => this.angaben().get('wer'));
  protected readonly neuSeit = computed(() => this.angaben().get('neuSeit'));
  protected readonly startseite = computed(() => Number(this.angaben().get('seite')) || 1);

  /** Stelle im Text der Startseite, so wie `120-134`. */
  protected readonly markiert = computed(() => {
    const [, anfang, ende] = /^(\d{1,9})-(\d{1,9})$/.exec(this.angaben().get('stelle') ?? '') ?? [];
    return Number(anfang) < Number(ende)
      ? { anfang: Number(anfang), ende: Number(ende) }
      : undefined;
  });

  private readonly fuerNummer = () => {
    const nummer = this.nummer();
    return nummer === undefined ? undefined : { pfad: { nummer } };
  };
  protected readonly einzelheiten = lies('/api/dokumente/{nummer}', this.fuerNummer);
  protected readonly inhalt = lies('/api/dokumente/{nummer}/inhalt', this.fuerNummer);

  protected readonly fakten = lies('/api/dokumente/{nummer}/fakten', this.fuerNummer);
  protected readonly alleFakten = linkedSignal({ source: this.nummer, computation: () => false });
  protected readonly gezeigteFakten = computed(() => {
    const fakten = this.fakten.hasValue() ? this.fakten.value() : [];
    return this.alleFakten() ? fakten : fakten.slice(0, FAKTEN_ZUERST);
  });

  /** Es nennt ein fremdes Konto, wie Rechnungen und manche Bescheide. */
  protected readonly zuBezahlen = computed(
    () =>
      this.fakten.hasValue() &&
      this.fakten
        .value()
        .some(({ art, personen, gemeinsam }) => art === 'IBAN' && !personen.length && !gemeinsam),
  );

  /** Gerade in den Papierkorb gelegt. Bis zum Verlassen der Seite lässt es sich hier zurückholen. */
  protected readonly geloescht = linkedSignal({ source: this.nummer, computation: () => false });

  private readonly betrachter = viewChild(Betrachter);
  private readonly beschraenkung = viewChild(BeschraenkungAbschnitt);

  protected zeigeStelle() {
    this.betrachter()?.zeigeStelle();
  }

  protected readonly fehlt = computed(() => {
    const fehler = this.einzelheiten.error();
    return (
      this.nummer() === undefined || (fehler instanceof HttpErrorResponse && fehler.status === 404)
    );
  });
  protected readonly titel = computed(() =>
    this.fehlt()
      ? this.t('dokument.nichtGefunden')
      : this.einzelheiten.hasValue()
        ? this.einzelheiten.value().dokument.titel
        : this.t('dokument.dokument'),
  );

  /** Dateien außerhalb der eigenen Ablage. Löscht jemand das Dokument, bleiben sie liegen. */
  protected readonly bleibt = computed(() =>
    this.einzelheiten.hasValue()
      ? this.einzelheiten
          .value()
          .dateien.filter(({ eigene, vermisstSeit }) => !eigene && !vermisstSeit)
          .map(({ pfad }) => pfad)
      : [],
  );

  protected readonly besitzer = computed(() =>
    this.einzelheiten.hasValue() ? besitzerVon(this.einzelheiten.value().dokument, this.texte) : '',
  );

  protected readonly unlesbar = computed(() => {
    const ergebnis = this.inhalt.hasValue() ? this.inhalt.value().ergebnis : undefined;
    return ergebnis && ergebnis !== 'GELESEN' ? UNLESBAR[ergebnis] : undefined;
  });

  protected readonly perEmail = computed(
    () =>
      this.einzelheiten.hasValue() &&
      this.einzelheiten.value().eingaenge.some(({ quelle }) => quelle === 'POSTFACH'),
  );

  /** Ob das Formular für Titel und Kategorie offen ist. */
  protected readonly bearbeitet = signal(false);

  protected gespeichert() {
    this.bearbeitet.set(false);
    this.ladeNeu();
  }

  protected readonly verlauf = lies('/api/verlauf', () => {
    const dokument = this.nummer();
    return dokument === undefined ? undefined : { suche: { dokument } };
  });

  /** Dazu, was nur am Dokument steht. Wohin die Datei gezogen ist, hat einen eigenen Abschnitt. */
  protected readonly ereignisse = computed((): Verlaufszeile[] => {
    if (!this.einzelheiten.hasValue()) {
      return [];
    }
    const { eingaenge, dateien } = this.einzelheiten.value();
    const gelesenAm = this.inhalt.hasValue() ? this.inhalt.value().gelesenAm : undefined;
    const { eintraege, weitere } = this.verlauf.hasValue()
      ? this.verlauf.value()
      : { eintraege: [], weitere: false };
    // Fehlen ältere Einträge, sähe es sonst aus, als wäre dazwischen nichts geschehen.
    const seit = weitere ? (eintraege.at(-1)?.am ?? '') : '';
    return [
      ...eintraege.filter(({ art }) => art !== 'datei_verschoben'),
      ...[
        ...eingaenge.map((eingang, i) => ({
          am: eingang.am,
          text: i
            ? angabe('dokument.nochEinmalGefunden', { quelle: herkunft(eingang) })
            : angabe('dokument.aufgenommen'),
        })),
        ...(gelesenAm ? [{ am: gelesenAm, text: angabe('dokument.inhaltGelesen') }] : []),
        ...dateien.flatMap(({ vermisstSeit, pfad }) =>
          vermisstSeit
            ? [{ am: vermisstSeit, text: angabe('dokument.nichtMehrAnIhremPlatz', { pfad }) }]
            : [],
        ),
      ].filter(({ am }) => am >= seit),
    ].sort((a, b) => b.am.localeCompare(a.am));
  });

  protected ladeNeu() {
    this.einzelheiten.reload();
    this.fakten.reload();
    this.verlauf.reload();
    this.beschraenkung()?.ladeNeu();
  }
}
