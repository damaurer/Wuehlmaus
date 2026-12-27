import {
  Component,
  type ElementRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { OffeneVorschlaege } from '../eingang/offene-vorschlaege';
import { type Angabe, Texte, angabe } from '../sprache/texte';

export type Verlaufseintrag = components['schemas']['Verlaufseintrag'];

/** Ohne `id` ist es etwas, das sich nur ansehen lässt, zum Beispiel wann die Datei gelesen wurde. */
export type Verlaufszeile =
  Verlaufseintrag | { readonly id?: undefined; readonly am: string; readonly text: Angabe };

const NACHSEHEN = 2000;

/** Was geschehen ist, das Neueste zuerst. Was sich zurücknehmen lässt, hat einen Knopf dafür. */
@Component({
  selector: 'app-verlaufsliste',
  imports: [Knopf, RouterLink],
  template: `
    <div #meldung class="meldung" tabindex="-1">
      <p role="status">{{ t(ergebnis()) }}</p>
      <div role="alert">
        @if (fehler(); as text) {
          <p class="hinweis">{{ t(text) }}</p>
        }
      </div>
    </div>
    <ol [attr.aria-label]="t('verlauf.liste')">
      @for (zeile of zeilen(); track zeile.id ?? $index) {
        <li>
          @if (zeile.id && mitDokument()) {
            <p class="titel">
              <a [routerLink]="['/dokumente', zeile.nummer]"
                ><bdi>{{ zeile.titel }}</bdi></a
              >
            </p>
          }
          <p>{{ t(zeile.text) }}</p>
          <p class="neben">{{ wann(zeile) }}</p>
          @if (zeile.id) {
            @switch (zeile.ruecknahme) {
              @case ('MOEGLICH') {
                @if (frage()?.id === zeile.id) {
                  <p class="hinweis" role="alert">{{ t(frage()!.text) }}</p>
                  <div class="knoepfe">
                    <button
                      type="button"
                      app-knopf
                      [attr.aria-disabled]="laeuft()"
                      (click)="nimmZurueck(zeile, true)"
                    >
                      {{ t('verlauf.trotzdem') }}
                    </button>
                    <button type="button" app-knopf (click)="brichAb()">
                      {{ t('verlauf.abbrechen') }}
                    </button>
                  </div>
                } @else {
                  <button
                    type="button"
                    app-knopf
                    [attr.aria-label]="t('verlauf.rueckgaengigVon', { was: zeile.text })"
                    [attr.aria-disabled]="laeuft()"
                    (click)="nimmZurueck(zeile)"
                  >
                    {{ t('aktion.rueckgaengigMachen') }}
                  </button>
                }
              }
              @case ('LAEUFT') {
                <p class="neben" role="status">{{ t(zeile.grund) }}</p>
              }
              @case ('GEHT_NICHT') {
                <p class="neben">{{ t('verlauf.gehtNicht', { grund: zeile.grund! }) }}</p>
              }
              @case ('ERLEDIGT') {
                <p class="neben">{{ t('verlauf.schonZurueck') }}</p>
              }
            }
          }
        </li>
      }
    </ol>
  `,
  styleUrl: './verlaufsliste.css',
})
export class Verlaufsliste {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly offene = inject(OffeneVorschlaege);

  readonly zeilen = input.required<readonly Verlaufszeile[]>();
  /** Nennt bei jedem Eintrag das Dokument. Auf dessen eigener Seite ist das nicht nötig. */
  readonly mitDokument = input(false);
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();

  protected readonly laeuft = signal(false);
  protected readonly ergebnis = signal<Angabe | undefined>(undefined);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  /** Danach sehen andere das Dokument als vorher. Das soll wissen, wer es zurücknimmt. */
  protected readonly frage = signal<{ id: string; text: Angabe } | undefined>(undefined);
  private readonly meldung = viewChild.required<ElementRef<HTMLElement>>('meldung');
  private readonly unterwegs = computed(() =>
    this.zeilen().some((zeile) => zeile.id && zeile.ruecknahme === 'LAEUFT'),
  );

  constructor() {
    effect((aufraeumen) => {
      if (this.unterwegs()) {
        const uhr = setInterval(() => this.veraltet.emit(), NACHSEHEN);
        aufraeumen(() => clearInterval(uhr));
      }
    });
  }

  protected wann(zeile: Verlaufszeile) {
    const zeitpunkt = this.texte.zeitpunkt(zeile.am);
    if (!zeile.id) {
      return zeitpunkt;
    }
    return zeile.person
      ? this.t('verlauf.vonPerson', { zeitpunkt, name: zeile.person })
      : this.t('verlauf.vonSelbst', { zeitpunkt });
  }

  protected brichAb() {
    this.frage.set(undefined);
    this.meldung().nativeElement.focus();
  }

  protected async nimmZurueck({ id, nummer, art }: Verlaufseintrag, sichtBestaetigt = false) {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.ergebnis.set(undefined);
    this.fehler.set(undefined);
    this.frage.set(undefined);
    try {
      await this.aenderung.sende('post', '/api/dokumente/{nummer}/verlauf/{eintrag}/ruecknahme', {
        pfad: { nummer, eintrag: id },
        inhalt: { sichtBestaetigt },
      });
      this.ergebnis.set(
        angabe(art === 'datei_verschoben' ? 'verlauf.erledigtDatei' : 'verlauf.erledigt'),
      );
      this.veraltet.emit();
      this.offene.ladeNeu();
      // Der Knopf, der gerade den Fokus hatte, verschwindet gleich.
      this.meldung().nativeElement.focus();
    } catch (fehler) {
      if (fehler instanceof HttpErrorResponse && fehler.status === 409) {
        this.frage.set({ id, text: fehlertext(fehler) });
      } else {
        this.fehler.set(fehlertext(fehler));
        this.veraltet.emit();
      }
    } finally {
      this.laeuft.set(false);
    }
  }
}
