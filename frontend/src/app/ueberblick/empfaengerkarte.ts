import { Component, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { Texte } from '../sprache/texte';
import { geld } from './geld';

type Empfaenger = components['schemas']['Mitteilungsempfaenger'];
type Grund = components['schemas']['Mitteilungsgrund'];

/** Einer, der von der neuen Anschrift oder Bankverbindung erfahren muss: warum, und wie es um ihn steht. */
@Component({
  selector: 'app-empfaengerkarte',
  imports: [Knopf, RouterLink],
  templateUrl: './empfaengerkarte.html',
  styleUrl: './empfaengerkarte.css',
})
export class Empfaengerkarte {
  protected readonly texte = inject(Texte);
  protected readonly t = this.texte.t;

  readonly empfaenger = input.required<Empfaenger>();
  /** Gerade wird etwas gespeichert. */
  readonly gesperrt = input(false);
  /** Der neue Stand */
  readonly gewaehlt = output<Empfaenger['stand']>();

  protected grund({ art, titel = '', tag, betrag = 0, waehrung = '', vermutlichBeendet }: Grund) {
    const zahlung = {
      name: titel,
      betrag: geld(this.texte, betrag, waehrung),
      tag: tag ? this.texte.kalendertag(tag) : '',
    };
    switch (art) {
      case 'VERTRAG':
        return vermutlichBeendet
          ? this.t('umzug.grund.vertragVorbei', { titel })
          : this.t('umzug.grund.vertrag', { titel });
      case 'BEHOERDE':
        return this.t('umzug.grund.behoerde', { titel });
      case 'VERSICHERUNG':
        return this.t('umzug.grund.versicherung', { titel });
      case 'BANK':
        return this.t('umzug.grund.bank', { titel });
      case 'ARBEITGEBER':
        return this.t('umzug.grund.arbeitgeber', { titel });
      case 'KONTAKT':
        return this.t('umzug.grund.kontakt', { titel });
      case 'ZAHLUNG':
        return titel
          ? this.t('umzug.grund.zahlungAls', zahlung)
          : this.t('umzug.grund.zahlung', zahlung);
      case 'EINGANG':
        return titel
          ? this.t('umzug.grund.eingangAls', zahlung)
          : this.t('umzug.grund.eingang', zahlung);
    }
  }

  protected zuGrund({ art, dokument }: Grund) {
    return art === 'VERTRAG' ? ['/ueberblick/vertraege', dokument] : ['/dokumente', dokument];
  }
}
