import {
  Component,
  DOCUMENT,
  ViewEncapsulation,
  computed,
  inject,
  output,
  signal,
} from '@angular/core';

/**
 * Druckt Seiten als Bilder. Den Druck einer Datei kann eine Seite im Browser nicht anstoßen.
 *
 * Steht direkt hinter `app-seite`, die beim Drucken verschwindet.
 */
@Component({
  selector: 'app-druckseiten',
  template: `
    @if (adressen(); as alle) {
      <div class="druck" aria-hidden="true">
        @for (adresse of alle; track adresse) {
          <img alt="" [src]="adresse" (load)="seiteGeladen()" (error)="brichAb()" />
        }
      </div>
    }
  `,
  encapsulation: ViewEncapsulation.None,
  styles: `
    app-druckseiten {
      display: block;
    }

    app-druckseiten .druck {
      position: absolute;
      width: 1px;
      height: 1px;
      overflow: hidden;
    }

    /* Gilt, solange die Seite offen ist. Die Bilder bringen ihren Rand selbst mit. */
    @page {
      margin: 0;
    }

    @media print {
      app-seite:has(+ app-druckseiten.druckt) {
        display: none;
      }

      app-druckseiten .druck {
        position: static;
        width: auto;
        height: auto;
        overflow: visible;
      }

      app-druckseiten img {
        display: block;
        width: 100%;
        max-height: 100vh;
        object-fit: contain;
        break-after: page;
      }

      app-druckseiten img:last-child {
        break-after: auto;
      }
    }
  `,
  host: { '[class.druckt]': 'laeuft()' },
})
export class Druckseiten {
  private readonly fenster = inject(DOCUMENT).defaultView;

  /** Eine Seite ließ sich nicht laden. Gedruckt ist dann nichts. */
  readonly gescheitert = output();
  protected readonly adressen = signal<readonly string[] | undefined>(undefined);
  /** Bis der Druckdialog wieder zu ist. */
  readonly laeuft = computed(() => !!this.adressen());
  private geladen = 0;

  drucke(adressen: readonly string[]) {
    this.geladen = 0;
    this.adressen.set(adressen);
  }

  protected seiteGeladen() {
    if (++this.geladen === this.adressen()?.length) {
      this.fenster?.addEventListener('afterprint', () => this.adressen.set(undefined), {
        once: true,
      });
      this.fenster?.print();
    }
  }

  protected brichAb() {
    this.adressen.set(undefined);
    this.gescheitert.emit();
  }
}
