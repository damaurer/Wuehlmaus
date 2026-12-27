import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, input, linkedSignal, output } from '@angular/core';
import { Aenderung } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';

export type Postfach = components['schemas']['Postfach'];

/** Verbindet ein Postfach oder ändert ein verbundenes. Das Backend meldet sich dort erst an, bevor es speichert. */
@Component({
  selector: 'app-postfach-formular',
  imports: [Eingabe, Formular, Knopf],
  template: `
    <form [app-formular]="speichere">
      @if (!postfach()) {
        <app-eingabe
          [titel]="t('postfach.adresse')"
          feld="adresse"
          [hoechstens]="254"
          [technisch]="true"
        />
      }
      <app-eingabe
        [titel]="t(postfach() ? 'postfach.neuesPasswort' : 'postfach.passwort')"
        feld="passwort"
        [passwort]="true"
        [pflicht]="!postfach()"
        [hilfe]="t(postfach() ? 'postfach.neuesPasswort.hilfe' : 'postfach.passwort.hilfe')"
      />
      <!-- Ohne Vorauswahl: Wer die Dokumente sieht, soll niemand übersehen. -->
      <fieldset>
        <legend>{{ t('postfach.sicht') }}</legend>
        <label>
          <input
            type="radio"
            name="sicht"
            value="ich"
            required
            [checked]="postfach()?.nurFuerMich === true"
          />
          <span
            >{{ t('postfach.sicht.ich') }}
            <span class="neben">{{ t('postfach.sicht.ich.erklaerung') }}</span></span
          >
        </label>
        <label>
          <input
            type="radio"
            name="sicht"
            value="alle"
            required
            [checked]="postfach()?.nurFuerMich === false"
          />
          <span
            >{{ t('postfach.sicht.alle') }}
            <span class="neben">{{ t('postfach.sicht.alle.erklaerung') }}</span></span
          >
        </label>
      </fieldset>
      <label class="haken">
        <input
          #haken
          type="checkbox"
          [checked]="mitServer()"
          (change)="mitServer.set(haken.checked)"
        />
        {{ t('postfach.mitServer') }}
      </label>
      @if (mitServer()) {
        <app-eingabe
          [titel]="t('postfach.rechner')"
          feld="rechner"
          [hoechstens]="253"
          [technisch]="true"
          [hilfe]="t('postfach.rechner.hilfe')"
          [wert]="postfach()?.rechner ?? ''"
        />
        <app-eingabe
          [titel]="t('postfach.port')"
          feld="port"
          [hoechstens]="5"
          [technisch]="true"
          [wert]="postfach()?.port?.toString() ?? '993'"
        />
        <label class="feld">
          {{ t('postfach.verschluesselung') }}
          <select name="verschluesselung">
            <option value="TLS">{{ t('postfach.verschluesselung.tls') }}</option>
            <option value="STARTTLS" [selected]="postfach()?.verschluesselung === 'STARTTLS'">
              {{ t('postfach.verschluesselung.starttls') }}
            </option>
          </select>
        </label>
        <app-eingabe
          [titel]="t('postfach.benutzer')"
          feld="benutzer"
          [hoechstens]="254"
          [technisch]="true"
          [pflicht]="false"
          [hilfe]="t('postfach.benutzer.hilfe')"
          [wert]="postfach()?.benutzer ?? ''"
        />
      }
      <button type="submit" app-knopf>
        {{ t(postfach() ? 'postfach.speichern' : 'postfach.verbinden') }}
      </button>
    </form>
  `,
  styleUrl: './postfach-formular.css',
})
export class PostfachFormular {
  protected readonly t = inject(Texte).t;
  private readonly aenderung = inject(Aenderung);

  /** Fehlt beim Verbinden. */
  readonly postfach = input<Postfach>();
  /** Nennt die Adresse. */
  readonly gespeichert = output<string>();

  protected readonly mitServer = linkedSignal({ source: this.postfach, computation: () => false });

  protected readonly speichere = async (werte: Record<string, string>) => {
    const inhalt = {
      nurFuerMich: werte['sicht'] === 'ich',
      ...(werte['passwort'] && { passwort: werte['passwort'] }),
      ...(this.mitServer() && {
        rechner: werte['rechner'],
        port: Number(werte['port']) || 0,
        verschluesselung: werte['verschluesselung'] as Postfach['verschluesselung'],
        benutzer: werte['benutzer'],
      }),
    };
    const postfach = this.postfach();
    try {
      if (postfach) {
        await this.aenderung.sende('put', '/api/postfaecher/{id}', {
          pfad: { id: postfach.id },
          inhalt,
        });
      } else {
        await this.aenderung.sende('post', '/api/postfaecher', {
          inhalt: { ...inhalt, adresse: werte['adresse'] },
        });
      }
    } catch (fehler) {
      if (
        fehler instanceof HttpErrorResponse &&
        fehler.error?.text?.schluessel === 'postfach.fehler.serverUnbekannt'
      ) {
        this.mitServer.set(true); // Der Text bittet darum.
      }
      throw fehler;
    }
    this.gespeichert.emit(postfach?.adresse ?? werte['adresse'].trim());
  };
}
