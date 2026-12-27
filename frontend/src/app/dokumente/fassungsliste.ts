import { Component, computed, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Schluessel } from '../../sprachen/sprachen';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Fassung = components['schemas']['Fassung'];

/** Ausgefüllte Formulare oder eigene Schreiben, die beim Original liegen. Löschen kann sie nur, wer sie abgelegt hat. */
@Component({
  selector: 'app-fassungsliste',
  imports: [Knopf, RouterLink],
  template: `
    @if (fassungen().length) {
      <h3>{{ t(titel()) }}</h3>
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
            @for (email of verschickt().get(fassung.id); track email.id) {
              <p>
                <a [routerLink]="['/versand', email.id]">{{
                  t('formular.fassung.verschickt', {
                    adresse: email.empfaenger,
                    tag: texte.zeitpunkt(email.am),
                  })
                }}</a>
              </p>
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
            } @else {
              <div class="knoepfe">
                <a
                  app-knopf
                  [routerLink]="fassung.schreiben ? '/versand/schreiben' : '/versand/formular'"
                  [queryParams]="{
                    dokument: nummer(),
                    art: fassung.schreiben?.toLowerCase(),
                    fassung: fassung.id,
                  }"
                  [attr.aria-label]="t('formular.fassung.senden', { name: fassung.name })"
                  >{{ t('formular.senden') }}</a
                >
                @if (fassung.loeschbar) {
                  <button type="button" app-knopf (click)="gefragt.set(fassung.id)">
                    {{ t('formular.fassung.loeschen') }}
                  </button>
                }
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
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);

  readonly nummer = input.required<number>();
  readonly fassungen = input.required<readonly Fassung[]>();
  readonly titel = input<Schluessel>('formular.fassungen');
  /** Mit einer Meldung, die das sagt. */
  readonly geloescht = output<Angabe>();

  private readonly emails = lies('/api/dokumente/{nummer}/versand', () =>
    this.fassungen().length ? { pfad: { nummer: this.nummer() } } : undefined,
  );
  /** Je Fassung, an wen die Person sie verschickt hat. */
  protected readonly verschickt = computed(() => {
    const emails = this.emails.hasValue() ? this.emails.value() : [];
    return new Map(
      this.fassungen().map(({ id }) => [
        id,
        emails.filter(({ zustand, fassungen }) => zustand === 'GESENDET' && fassungen.includes(id)),
      ]),
    );
  });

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
