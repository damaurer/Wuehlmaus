import { Component, inject, input, output, signal } from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Fassung = components['schemas']['Fassung'];

/** Die ausgefüllten Dateien, die beim Original liegen. Löschen kann sie nur, wer sie abgelegt hat. */
@Component({
  selector: 'app-fassungsliste',
  imports: [Knopf],
  template: `
    @if (fassungen().length) {
      <h3>{{ t('formular.fassungen') }}</h3>
      <ul>
        @for (fassung of fassungen(); track fassung.id) {
          <li>
            <a
              download
              [href]="
                '/api/dokumente/' + nummer() + '/formular/fassungen/' + fassung.id + '?ngsw-bypass'
              "
              ><bdi>{{ fassung.name }}</bdi></a
            >
            <p class="neben">{{ t(herkunft(fassung)) }}</p>
            @if (fassung.unterschrieben) {
              <p class="neben">{{ t('formular.fassung.unterschrieben') }}</p>
            }
            @if (gefragt() === fassung.id) {
              <p>{{ t('formular.fassung.wirklich') }}</p>
              <div class="knoepfe">
                <button type="button" app-knopf (click)="loesche(fassung.id)">
                  {{ t('formular.fassung.loeschen') }}
                </button>
                <button type="button" app-knopf (click)="gefragt.set('')">
                  {{ t('allgemein.abbrechen') }}
                </button>
              </div>
            } @else if (fassung.loeschbar) {
              <div class="knoepfe">
                <button type="button" app-knopf (click)="gefragt.set(fassung.id)">
                  {{ t('formular.fassung.loeschen') }}
                </button>
              </div>
            }
          </li>
        }
      </ul>
      <div role="alert">
        @if (fehler(); as text) {
          <p class="hinweis">{{ t(text) }}</p>
        }
      </div>
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
  styles: `
    h3 {
      margin-top: 10px;
      font-size: 1rem;
    }
    .knoepfe {
      margin-top: 8px;
    }
  `,
})
export class Fassungsliste {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  readonly fassungen = input.required<readonly Fassung[]>();
  /** Mit einer Meldung, die das sagt. */
  readonly geloescht = output<Angabe>();

  /** Die Fassung, zu der gerade die Rückfrage steht. */
  protected readonly gefragt = signal('');
  protected readonly fehler = signal<Angabe | undefined>(undefined);

  protected herkunft({ person, am, groesse }: Fassung) {
    const angaben = { tag: this.texte.tag(am), groesse: this.texte.groesse(groesse) };
    return person
      ? angabe('formular.fassung.von', { name: person, ...angaben })
      : angabe('formular.fassung.ohneName', angaben);
  }

  protected async loesche(id: string) {
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('delete', '/api/dokumente/{nummer}/formular/fassungen/{id}', {
        pfad: { nummer: this.nummer(), id },
      });
      this.gefragt.set('');
      this.geloescht.emit(angabe('formular.fassung.geloescht'));
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
