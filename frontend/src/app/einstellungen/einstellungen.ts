import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Anmeldung } from '../anmeldung/anmeldung';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Ersatzbetrieb } from '../dokumente/ersatzbetrieb';
import { OffenePunkte } from '../einrichtung/offene-punkte';
import { Installation } from '../rahmen/installation';
import { Gruppen } from './gruppen';
import { LlmPc } from './llm-pc';
import { MeinKonto } from './mein-konto';
import { Personen } from './personen';
import { Sicherung } from './sicherung';
import { Sprachmodell } from './sprachmodell';
import { Websuche } from './websuche';
import { Ziele } from './ziele';
import { Texte } from '../sprache/texte';
import { Bundeslandwahl } from '../ueberblick/bundeslandwahl';

@Component({
  selector: 'app-einstellungen',
  imports: [
    Bundeslandwahl,
    Ersatzbetrieb,
    Gruppen,
    Knopf,
    LlmPc,
    MeinKonto,
    OffenePunkte,
    Personen,
    RouterLink,
    Seite,
    Sicherung,
    Sprachmodell,
    Websuche,
    Ziele,
  ],
  templateUrl: './einstellungen.html',
  styleUrl: './einstellungen.css',
})
export class Einstellungen {
  protected readonly t = inject(Texte).t;
  protected readonly anmeldung = inject(Anmeldung);
  protected readonly installation = inject(Installation);
  protected readonly zustand = lies('/api/zustand');

  constructor() {
    // Ist die Person inzwischen Verwalter, erscheinen hier die Abschnitte dafür.
    void this.anmeldung.frischeAuf();
  }

  protected readonly hinweise = computed(() =>
    this.zustand.hasValue() ? this.zustand.value().hinweise : [],
  );

  protected readonly ersatzmodell = computed(() =>
    this.zustand.hasValue() ? this.zustand.value().ersatzmodell : undefined,
  );

  protected readonly ersatzbetrieb = computed(() =>
    this.zustand.hasValue() ? this.zustand.value().ersatzbetrieb : undefined,
  );

  protected readonly meldung = computed((): Schluessel => {
    if (this.zustand.isLoading()) {
      return 'zustand.wirdGeprueft';
    }
    return this.zustand.hasValue() && this.zustand.value().bereit
      ? 'zustand.bereit'
      : 'zustand.nichtBereit';
  });
}
