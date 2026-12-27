import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Symbolbild } from '../bausteine/symbol';
import { besitzerVon } from '../dokumente/besitzer';
import { ALLE, Personenwahl, vorfilterMitFuerMich } from '../dokumente/personenwahl';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type OffenesFormular = components['schemas']['OffenesFormular'];

/** Vorausgefüllte Formulare, die noch jemand prüfen soll. Was am frühesten zurückmuss, steht oben. */
@Component({
  selector: 'app-formulare',
  imports: [Knopf, Personenwahl, RouterLink, Seite, Symbolbild],
  template: `
    <app-seite [titel]="t('formulare.titel')">
      <p>{{ t('formulare.erklaerung') }}</p>
      <app-personenwahl [fuerMich]="true" [wer]="wer()" (gewaehlt)="waehlePerson($event)" />
      <p role="status">{{ t(stand()) }}</p>
      <div role="alert">
        @if (liste.error(); as grund) {
          <p class="hinweis">{{ t(fehlertext(grund)) }}</p>
        }
      </div>
      @if (liste.hasValue()) {
        <ul>
          @for (formular of liste.value(); track formular.dokument.nummer) {
            <li>
              <a [routerLink]="['/dokumente', formular.dokument.nummer, 'formular']">
                <span class="text">
                  <strong
                    ><bdi>{{ formular.dokument.titel }}</bdi></strong
                  >
                  @if (formular.frist; as tag) {
                    <span>{{ t('formular.frist', { tag: texte.kalendertag(tag) }) }}</span>
                  }
                  <span class="neben">{{ wem(formular) }}</span>
                </span>
                <app-symbol name="weiter" />
              </a>
            </li>
          }
        </ul>
        @if (!liste.value().length && wer() !== alle) {
          <button type="button" app-knopf (click)="waehlePerson(alle)">
            {{ t('formulare.alleZeigen') }}
          </button>
        }
      }
    </app-seite>
  `,
  styleUrl: './ueberblick.css',
})
export class Formulare {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly router = inject(Router);
  private readonly angaben = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly fehlertext = fehlertext;
  protected readonly alle = ALLE;
  protected readonly wer = computed(() => this.angaben().get('wer') ?? undefined);
  protected readonly liste = lies('/api/formulare', () => ({
    suche: vorfilterMitFuerMich(this.wer()),
  }));
  protected readonly stand = computed((): Angabe | undefined => {
    if (!this.liste.hasValue()) {
      return this.liste.isLoading() ? angabe('suche.wirdGeladen') : undefined;
    }
    const anzahl = this.liste.value().length;
    return anzahl ? angabe('formulare.anzahl', { anzahl }) : angabe('formulare.leer');
  });

  protected wem({ dokument }: OffenesFormular) {
    return besitzerVon(dokument, this.texte);
  }

  protected waehlePerson(wer: string | null) {
    void this.router.navigate([], { queryParams: { wer }, queryParamsHandling: 'merge' });
  }
}
