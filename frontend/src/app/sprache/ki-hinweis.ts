import { Component, inject } from '@angular/core';
import { DEUTSCH } from '../../sprachen/sprachen';
import { Texte } from './texte';

/** Sagt bei jeder Sprache außer dem deutschen Original, woher die Übersetzung stammt. */
@Component({
  selector: 'app-ki-hinweis',
  template: `
    @if (sprache() !== deutsch) {
      <p>{{ t('sprache.kiHinweis') }}</p>
    }
  `,
  styles: `
    p {
      color: var(--farbe-nebentext);
      font-size: 0.875rem;
    }
  `,
})
export class KiHinweis {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  protected readonly sprache = this.texte.sprache;
  protected readonly deutsch = DEUTSCH;
}
