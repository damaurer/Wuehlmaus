import { Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { kalendertag, zeitpunkt } from '../anmeldung/zeitpunkt';
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { AngabenFormular } from './angaben-formular';
import { besitzerVon } from './besitzer';
import { Betrachter } from './betrachter';
import { begruende, ordnerpfad } from './einordnung';

type Quellenart = components['schemas']['Eingang']['quelle'];

const QUELLEN: Record<Quellenart, string> = {
  BESTAND: 'Ordner mit vorhandenen Dokumenten',
  ORDNER: 'Überwachter Ordner',
};

const UNLESBAR: Record<
  Exclude<components['schemas']['Inhalt']['ergebnis'], 'GELESEN' | undefined>,
  string
> = {
  PASSWORT: 'Die Datei ist mit einem Passwort geschützt. Die Wühlmaus kann nicht hineinsehen.',
  BESCHAEDIGT: 'Die Datei ist beschädigt und lässt sich nicht lesen.',
  UNBEKANNT: 'Aus diesem Format kann die Wühlmaus keinen Text lesen.',
  ZU_GROSS: 'Die Datei ist zu groß, um ihren Text zu lesen.',
  ABGEBROCHEN: 'Das Lesen der Datei hat zu lange gedauert und wurde abgebrochen.',
};

/** Ein Dokument mit Betrachter, Ort, Herkunft und Verlauf. */
@Component({
  selector: 'app-dokument',
  imports: [AngabenFormular, Betrachter, Knopf, RouterLink, Seite],
  templateUrl: './dokument.html',
  styleUrl: './dokument.css',
})
export class Dokumentseite {
  private readonly weg = inject(ActivatedRoute);
  private readonly pfad = toSignal(this.weg.paramMap, { requireSync: true });
  private readonly angaben = toSignal(this.weg.queryParamMap, { requireSync: true });

  protected readonly quellen = QUELLEN;
  protected readonly fehlertext = fehlertext;
  protected readonly kalendertag = kalendertag;
  protected readonly begruende = begruende;
  protected readonly ordnerpfad = ordnerpfad;
  /** Bei einer Adresse ohne Nummer gibt es nichts zu laden. */
  protected readonly nummer = computed(() => {
    const nummer = this.pfad().get('nummer') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });
  protected readonly frage = computed(() => this.angaben().get('frage') ?? '');
  protected readonly wer = computed(() => this.angaben().get('wer'));
  protected readonly startseite = computed(() => Number(this.angaben().get('seite')) || 1);

  private readonly fuerNummer = () => {
    const nummer = this.nummer();
    return nummer === undefined ? undefined : { pfad: { nummer } };
  };
  protected readonly einzelheiten = lies('/api/dokumente/{nummer}', this.fuerNummer);
  protected readonly inhalt = lies('/api/dokumente/{nummer}/inhalt', this.fuerNummer);

  protected readonly fehlt = computed(() => {
    const fehler = this.einzelheiten.error();
    return (
      this.nummer() === undefined || (fehler instanceof HttpErrorResponse && fehler.status === 404)
    );
  });
  protected readonly titel = computed(() =>
    this.fehlt()
      ? 'Dokument nicht gefunden'
      : this.einzelheiten.hasValue()
        ? this.einzelheiten.value().dokument.titel
        : 'Dokument',
  );

  protected readonly besitzer = computed(() =>
    this.einzelheiten.hasValue() ? besitzerVon(this.einzelheiten.value().dokument) : '',
  );

  protected readonly alternativen = computed(() =>
    this.einzelheiten.hasValue()
      ? (this.einzelheiten.value().einordnung?.alternativen ?? [])
          .map(({ besitzer, kategorie }) => ordnerpfad([besitzer, kategorie]))
          .join(', ')
      : '',
  );

  protected readonly unlesbar = computed(() => {
    const ergebnis = this.inhalt.hasValue() ? this.inhalt.value().ergebnis : undefined;
    return ergebnis && ergebnis !== 'GELESEN' ? UNLESBAR[ergebnis] : undefined;
  });

  /** Ob das Formular für Titel und Kategorie offen ist. */
  protected readonly bearbeitet = signal(false);

  protected gespeichert() {
    this.bearbeitet.set(false);
    this.einzelheiten.reload();
  }

  protected readonly verlauf = computed(() => {
    if (!this.einzelheiten.hasValue()) {
      return [];
    }
    const { eingaenge, dateien } = this.einzelheiten.value();
    const gelesenAm = this.inhalt.hasValue() ? this.inhalt.value().gelesenAm : undefined;
    return [
      ...eingaenge.map(({ am, quelle }, i) => ({
        am,
        was: i ? `Noch einmal gefunden: ${QUELLEN[quelle]}` : 'Aufgenommen',
      })),
      ...(gelesenAm ? [{ am: gelesenAm, was: 'Inhalt gelesen' }] : []),
      ...dateien.flatMap(({ vermisstSeit, pfad }) =>
        vermisstSeit ? [{ am: vermisstSeit, was: `Nicht mehr an ihrem Platz: ${pfad}` }] : [],
      ),
    ]
      .sort((a, b) => a.am.localeCompare(b.am))
      .map(({ am, was }) => ({ was, am: zeitpunkt(am) }));
  });

  protected groesse(bytes: number) {
    if (bytes < 1000) {
      return `${bytes}\u00a0Byte`;
    }
    const [wert, einheit] = bytes < 1e6 ? [bytes / 1e3, 'KB'] : [bytes / 1e6, 'MB'];
    return `${wert.toLocaleString('de-DE', { maximumFractionDigits: wert < 10 ? 1 : 0 })}\u00a0${einheit}`;
  }
}
