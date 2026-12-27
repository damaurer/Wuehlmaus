import { Component, computed, inject, linkedSignal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Aenderung, fehlertext, lies } from '../api/api';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { Seite } from '../bausteine/seite';
import { Texte } from '../sprache/texte';
import { type Anhang, Versandfelder, versandangaben } from './versandfelder';

/** Schreibt eine E-Mail, auf Wunsch mit einem Dokument im Anhang. Danach öffnet sich die Vorschau, hinaus geht noch nichts. */
@Component({
  selector: 'app-neue-email',
  imports: [Formular, Knopf, RouterLink, Seite, Versandfelder],
  template: `
    <app-seite [titel]="t('versand.neu')">
      <a aktionen app-knopf routerLink="/versand">{{ t('versand.zuPostausgang') }}</a>
      @if (dokument.error(); as fehler) {
        <p role="alert">{{ t(fehlertext(fehler)) }}</p>
      }
      @if (nummer() === undefined || dokument.hasValue()) {
        <form [app-formular]="speichere">
          <app-versandfelder [betreff]="titel()" [(anhaenge)]="anhaenge" />
          <button type="submit" app-knopf art="haupt">{{ t('versand.weiter') }}</button>
        </form>
      }
    </app-seite>
  `,
})
export class NeueEmail {
  protected readonly t = inject(Texte).t;
  protected readonly fehlertext = fehlertext;
  private readonly aenderung = inject(Aenderung);
  private readonly router = inject(Router);
  private readonly fragen = toSignal(inject(ActivatedRoute).queryParamMap, { requireSync: true });

  protected readonly nummer = computed(() => {
    const nummer = this.fragen().get('dokument') ?? '';
    return /^\d{1,15}$/.test(nummer) ? Number(nummer) : undefined;
  });
  protected readonly dokument = lies('/api/dokumente/{nummer}', () => {
    const nummer = this.nummer();
    return nummer === undefined ? undefined : { pfad: { nummer } };
  });
  protected readonly titel = computed(() =>
    this.dokument.hasValue() ? this.dokument.value().dokument.titel : '',
  );
  protected readonly anhaenge = linkedSignal((): readonly Anhang[] => {
    const dokument = this.nummer();
    const name = this.titel();
    return dokument !== undefined && name ? [{ dokument, name }] : [];
  });

  protected readonly speichere = async (werte: Record<string, string>) => {
    const { id } = await this.aenderung.sende('post', '/api/versand', {
      inhalt: versandangaben(werte, this.anhaenge()),
    });
    await this.router.navigate(['/versand', id]);
  };
}
