import { Component, inject, input } from '@angular/core';
import { lies } from '../api/api';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

/** Mit welchen E-Mails das Dokument kam. Bleibt leer, wenn die Person davon nichts wissen darf. */
@Component({
  selector: 'app-email-abschnitt',
  imports: [Knopf],
  template: `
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
          @if (email.original) {
            <a
              app-knopf
              download
              [href]="'/api/dokumente/' + nummer() + '/emails/' + email.id + '/datei?ngsw-bypass'"
              >{{ t('email.herunterladen') }}</a
            >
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
}
