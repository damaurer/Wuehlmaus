import { Component, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte } from '../sprache/texte';

/** Mit welchen E-Mails das Dokument kam. Bleibt leer, wenn die Person davon nichts wissen darf. */
@Component({
  selector: 'app-email-abschnitt',
  imports: [Knopf, RouterLink],
  template: `
    <div role="alert">
      @if (fehler()) {
        <p>{{ t(fehler()) }}</p>
      }
    </div>
    @if (emails.hasValue()) {
      @for (email of emails.value(); track email.id) {
        <section>
          <h2>{{ t('email.titel') }}</h2>
          <dl>
            <div>
              <dt>{{ t('email.absender') }}</dt>
              <dd>
                <bdi>{{ email.absender ?? t('email.ohneAbsender') }}</bdi>
              </dd>
            </div>
            <div>
              <dt>{{ t('email.betreff') }}</dt>
              <dd>
                <bdi>{{ email.betreff ?? t('email.ohneBetreff') }}</bdi>
              </dd>
            </div>
            @if (email.gesendetAm; as am) {
              <div>
                <dt>{{ t('email.gesendetAm') }}</dt>
                <dd>{{ zeitpunkt(am) }}</dd>
              </div>
            }
          </dl>
          @if (email.ausgelassen) {
            <p class="neben">
              {{ t('email.ausgelassen', { anzahl: email.ausgelassen }) }}
            </p>
          }
          @if (email.beantwortbar) {
            <a app-knopf routerLink="/versand/antwort" [queryParams]="{ email: email.id }">{{
              t('antwort.knopf')
            }}</a>
          }
          @if (email.original) {
            <a
              app-knopf
              download
              [href]="'/api/dokumente/' + nummer() + '/emails/' + email.id + '/datei?ngsw-bypass'"
              >{{ t('email.herunterladen') }}</a
            >
          }
          @if (email.postfach && email.adresse) {
            @if (email.absenderEinlesen === false) {
              <p class="neben" role="status">
                {{ t('absender.gemerkt.ueberspringen', { adresse: email.adresse }) }}
                <a
                  routerLink="/quellen/uebersprungen"
                  [queryParams]="{ postfach: email.postfach }"
                  >{{ t('absender.verwalten') }}</a
                >
              </p>
            } @else {
              <button type="button" app-knopf (click)="ueberspringe(email.postfach, email.adresse)">
                {{ t('absender.kuenftigUeberspringen') }}
              </button>
            }
          }
        </section>
      }
    }
  `,
  styleUrl: './email-abschnitt.css',
})
export class EmailAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly zeitpunkt = this.texte.zeitpunkt;

  readonly nummer = input.required<number>();
  protected readonly emails = lies('/api/dokumente/{nummer}/emails', () => ({
    pfad: { nummer: this.nummer() },
  }));
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly aenderung = inject(Aenderung);

  /** Dieses Dokument bleibt, es geht nur um neue E-Mails. */
  protected async ueberspringe(id: string, adresse: string) {
    this.fehler.set(undefined);
    try {
      await this.aenderung.sende('put', '/api/postfaecher/{id}/absender', {
        pfad: { id },
        inhalt: { adresse, einlesen: false },
      });
      this.emails.reload();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    }
  }
}
