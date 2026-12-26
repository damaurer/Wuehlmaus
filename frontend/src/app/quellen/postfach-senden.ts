import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, input, output, signal } from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import type { Postfach } from './postfach-formular';

type Sendeangaben = components['schemas']['Sendeangaben'];

/** Erlaubt das Verschicken mit einem Postfach. Das Backend meldet sich beim Mailserver erst an, bevor es das speichert. */
@Component({
  selector: 'app-postfach-senden',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <label class="schalter">
      <input
        #schalter
        type="checkbox"
        role="switch"
        [attr.aria-label]="t('postfach.sendenVon', { name: postfach().adresse })"
        [checked]="postfach().senden"
        [disabled]="laeuft()"
        (change)="schalte(schalter)"
      />
      {{ t('postfach.senden') }}
    </label>
    <p class="neben">
      {{ t(postfach().senden ? 'postfach.senden.an' : 'postfach.senden.erklaerung') }}
    </p>
    <div role="alert">
      @if (fehler()) {
        <p class="hinweis">{{ t(fehler()) }}</p>
      }
    </div>
    @if (mitServer() && !postfach().senden) {
      <form [app-formular]="speichere">
        <app-eingabe
          [titel]="t('postfach.senden.rechner')"
          feld="rechner"
          [hoechstens]="253"
          [technisch]="true"
          [hilfe]="t('postfach.senden.rechner.hilfe')"
          [wert]="postfach().sendeserver?.rechner ?? ''"
        />
        <app-eingabe
          [titel]="t('postfach.port')"
          feld="port"
          [hoechstens]="5"
          [technisch]="true"
          [wert]="postfach().sendeserver?.port?.toString() ?? '465'"
        />
        <label class="feld">
          {{ t('postfach.verschluesselung') }}
          <select name="verschluesselung">
            <option value="TLS">{{ t('postfach.senden.tls') }}</option>
            <option
              value="STARTTLS"
              [selected]="postfach().sendeserver?.verschluesselung === 'STARTTLS'"
            >
              {{ t('postfach.senden.starttls') }}
            </option>
          </select>
        </label>
        <app-eingabe
          [titel]="t('postfach.benutzer')"
          feld="benutzer"
          [hoechstens]="254"
          [technisch]="true"
          [pflicht]="false"
          [hilfe]="t('postfach.senden.benutzer.hilfe')"
          [wert]="postfach().sendeserver?.benutzer ?? ''"
        />
        <app-eingabe
          [titel]="t('postfach.passwort')"
          feld="passwort"
          [passwort]="true"
          [pflicht]="false"
          [hilfe]="t('postfach.senden.passwort.hilfe')"
        />
        <button type="submit" app-knopf>{{ t('postfach.senden.pruefen') }}</button>
      </form>
    }
  `,
  styleUrls: ['./postfach-formular.css', './postfach-abschnitt.css', './schalter.css'],
  styles: `
    .schalter {
      display: flex;
      align-items: center;
      gap: 8px;
      min-height: var(--bedienhoehe);
      cursor: pointer;
    }
  `,
})
export class PostfachSenden {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  readonly postfach = input.required<Postfach>();
  /** Etwas ist geändert, und die Seite soll es sagen. */
  readonly fertig = output<Angabe>();

  protected readonly laeuft = signal(false);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  /** Zeigt die Felder für den Server, wenn er sich aus der Adresse nicht ergibt. */
  protected readonly mitServer = signal(false);

  protected async schalte(schalter: HTMLInputElement) {
    const erlaubt = schalter.checked;
    this.laeuft.set(true);
    this.fehler.set(undefined);
    this.mitServer.set(false);
    try {
      await this.sende({ erlaubt });
    } catch (fehler) {
      schalter.checked = !erlaubt;
      const grund = fehlertext(fehler);
      this.fehler.set(grund);
      this.mitServer.set(
        erlaubt &&
          fehler instanceof HttpErrorResponse &&
          fehler.status === 400 &&
          grund.schluessel !== 'versand.fehler.anmeldung',
      );
    } finally {
      this.laeuft.set(false);
    }
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    this.fehler.set(undefined);
    await this.sende({
      erlaubt: true,
      rechner: werte['rechner'],
      port: Number(werte['port']) || 0,
      verschluesselung: werte['verschluesselung'] as Sendeangaben['verschluesselung'],
      benutzer: werte['benutzer'],
      ...(werte['passwort'] && { passwort: werte['passwort'] }),
    });
    this.mitServer.set(false);
  };

  private async sende(inhalt: Sendeangaben) {
    const { id, adresse } = this.postfach();
    await this.aenderung.sende('put', '/api/postfaecher/{id}/senden', { pfad: { id }, inhalt });
    this.fertig.emit(
      angabe(inhalt.erlaubt ? 'postfach.senden.erlaubt' : 'postfach.senden.verboten', {
        name: adresse,
      }),
    );
  }
}
