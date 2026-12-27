import { Component, DOCUMENT, effect, inject, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet, TitleStrategy } from '@angular/router';
import { distinctUntilChanged, filter, map, skip } from 'rxjs';
import { Anbieterergebnis } from './anmeldung/anbieterergebnis';
import { Anmeldung } from './anmeldung/anmeldung';
import { Zugang } from './anmeldung/zugang';
import { Knopf } from './bausteine/knopf';
import { Symbolbild } from './bausteine/symbol';
import { Einrichtung } from './einrichtung/einrichtung';
import { Neuigkeiten } from './neuigkeiten/neuigkeiten';
import { Aktualisierung } from './rahmen/aktualisierung';
import { BEREICHE, menueAus } from './rahmen/bereiche';
import { Heimnetz } from './rahmen/heimnetz';
import { Installation } from './rahmen/installation';
import { Navigation } from './rahmen/navigation';
import { WeitereBereiche } from './rahmen/weitere-bereiche';
import { KiHinweis } from './sprache/ki-hinweis';
import { Texte } from './sprache/texte';

@Component({
  imports: [
    Einrichtung,
    KiHinweis,
    Knopf,
    Navigation,
    Neuigkeiten,
    RouterLink,
    RouterOutlet,
    Symbolbild,
    WeitereBereiche,
    Zugang,
  ],
  selector: 'app-root',
  styleUrl: './app.css',
  templateUrl: './app.html',
})
export class App {
  private readonly dokument = inject(DOCUMENT);
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly anmeldung = inject(Anmeldung);
  protected readonly heimnetz = inject(Heimnetz);
  protected readonly aktualisierung = inject(Aktualisierung);
  protected readonly menue = menueAus(BEREICHE);

  constructor() {
    // Liest seine Angabe aus der Adresse, bevor der Router sie auswertet.
    inject(Anbieterergebnis);
    this.heimnetz.beobachte();
    this.aktualisierung.beobachte();
    inject(Installation).beobachte();

    effect(() => {
      this.heimnetz.rueckkehren();
      untracked(() => void this.anmeldung.lade());
    });

    const router = inject(Router);
    const titel = inject(TitleStrategy);
    effect(() => {
      this.texte.sprache();
      untracked(() => titel.updateTitle(router.routerState.snapshot));
    });
    let vorher = this.anmeldung.schritt();
    effect(() => {
      const schritt = this.anmeldung.schritt();
      untracked(() => titel.updateTitle(router.routerState.snapshot));
      if (vorher !== 'laden' && schritt !== vorher) {
        setTimeout(() => this.zumInhalt());
      }
      vorher = schritt;
    });

    // Nach einem Wechsel liest das Vorleseprogramm die neue Überschrift, beim ersten Laden die Seite.
    // Ändert sich nur der Teil hinter dem Fragezeichen, ist es dieselbe Ansicht, etwa mit neuer Suche.
    router.events
      .pipe(
        filter((ereignis) => ereignis instanceof NavigationEnd),
        map((ereignis) => ereignis.urlAfterRedirects.split('?')[0]),
        distinctUntilChanged(),
        skip(1),
        takeUntilDestroyed(),
      )
      .subscribe(() =>
        setTimeout(() => this.zumInhalt(router.parseUrl(router.url).fragment ?? undefined)),
      );
  }

  /** Der Fokus stand auf etwas, das gerade verschwindet. */
  protected nachWechsel() {
    setTimeout(() => this.zumInhalt());
  }

  /** @param abschnitt dessen Überschrift, wenn es ihn gibt, sonst die der Seite */
  protected zumInhalt(abschnitt?: string) {
    const gemeint = abschnitt
      ? this.dokument.getElementById(abschnitt)?.querySelector<HTMLElement>('h2')
      : undefined;
    gemeint?.setAttribute('tabindex', '-1');
    (gemeint ?? this.dokument.querySelector<HTMLElement>('main h1'))?.focus();
  }
}
