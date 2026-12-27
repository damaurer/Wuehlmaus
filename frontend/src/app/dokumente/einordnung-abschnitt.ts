import {
  Component,
  type ElementRef,
  computed,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Aenderung, fehlertext } from '../api/api';
import type { components } from '../api/beschreibung';
import { Knopf } from '../bausteine/knopf';
import { OffeneVorschlaege } from '../eingang/offene-vorschlaege';
import { type Angabe, Texte, angabe } from '../sprache/texte';
import { alternativerOrdner, begruende, llmMeint, ordnerpfad } from './einordnung';
import { Ordnerwahl } from './ordnerwahl';

/** In welchem Ordner ein Dokument liegt und warum. Ändern lässt sich das jederzeit. */
@Component({
  selector: 'app-einordnung-abschnitt',
  imports: [Knopf, Ordnerwahl],
  template: `
    <h2 #ueberschrift tabindex="-1">{{ t('einordnung.titel') }}</h2>
    @let e = einordnung();
    <p class="pfad">
      <bdi>{{ ordner().length ? ordnerpfad(ordner(), t) : t('vorschlag.keinOrdner') }}</bdi>
    </p>
    <p role="status" class="neben">{{ t(stand()) }}</p>
    @if (e?.unsicher && fraglich()) {
      <p class="hinweis">{{ t('einordnung.unsicher') }}</p>
    }
    @if (e) {
      @if (fraglich() && llmMeint(e, t); as meinung) {
        <p>{{ t(meinung) }}</p>
      }
      <ul>
        @for (grund of e.gruende; track $index) {
          <li>{{ t(begruende(grund)) }}</li>
        }
        @if (e.teilweiseGelesen) {
          <li>{{ t('einordnung.teilweiseGelesen') }}</li>
        }
        @if (e.alternativen.length) {
          <li>{{ t('einordnung.auchMoeglich', { alternativen: alternativen() }) }}</li>
        }
      </ul>
    }
    <div role="alert">
      @if (fehler(); as text) {
        <p class="hinweis">{{ t(text) }}</p>
      }
    </div>
    <div class="knoepfe">
      @if (e?.zustand === 'VORGESCHLAGEN') {
        <button type="button" app-knopf [attr.aria-disabled]="laeuft()" (click)="bestaetige()">
          {{ t('vorschlag.bestaetigen') }}
        </button>
      }
      <button type="button" app-knopf [attr.aria-expanded]="offen()" (click)="offen.set(!offen())">
        {{ t('vorschlag.andererOrdner') }}
      </button>
    </div>
    @if (offen()) {
      <app-ordnerwahl
        [dokumente]="[{ nummer: nummer(), einordnung: e?.id }]"
        [alternativen]="e?.alternativen ?? []"
        [ohneOrdner]="!ordner().length"
        (verschoben)="fertig()"
        (veraltet)="ueberholt($event)"
      />
    }
  `,
  styleUrl: './einordnung-abschnitt.css',
})
export class EinordnungAbschnitt {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly offene = inject(OffeneVorschlaege);

  readonly nummer = input.required<number>();
  /** Namen, der oberste zuerst. Leer, solange es in keinem liegt. */
  readonly ordner = input.required<string[]>();
  readonly einordnung = input<components['schemas']['Einordnung']>();
  /** Es gibt etwas Neues zu laden. */
  readonly veraltet = output();

  protected readonly begruende = begruende;
  protected readonly llmMeint = llmMeint;
  protected readonly ordnerpfad = ordnerpfad;
  protected readonly offen = signal(false);
  protected readonly laeuft = signal(false);
  protected readonly fehler = signal<Angabe | undefined>(undefined);
  private readonly ueberschrift = viewChild.required<ElementRef<HTMLElement>>('ueberschrift');

  /** Hat ein Mensch entschieden, zählt nicht mehr, wie sicher sich die Wühlmaus war. */
  protected readonly fraglich = computed(() =>
    ['VORGESCHLAGEN', 'AUTOMATISCH'].includes(this.einordnung()?.zustand ?? ''),
  );

  protected readonly alternativen = computed(() =>
    (this.einordnung()?.alternativen ?? [])
      .map((alternative) => alternativerOrdner(alternative, this.t))
      .join(', '),
  );

  protected readonly stand = computed((): Angabe | undefined => {
    const { zustand, fristBis, entschiedenVon: name } = this.einordnung() ?? {};
    switch (zustand) {
      case 'VORGESCHLAGEN':
        return angabe('vorschlag.frist', { tag: this.texte.tag(fristBis!) });
      case 'AUTOMATISCH':
        return angabe('vorschlag.angenommen');
      case 'BESTAETIGT':
        return name
          ? angabe('vorschlag.bestaetigtVon', { name })
          : angabe('vorschlag.vonHandBestaetigt');
      case 'GEAENDERT':
        return name
          ? angabe('vorschlag.gewaehltVon', { name })
          : angabe('vorschlag.vonHandGewaehlt');
      default:
        return undefined;
    }
  });

  protected async bestaetige() {
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    try {
      await this.aenderung.sende('post', '/api/vorschlaege/bestaetigung', {
        inhalt: { dokumente: [{ nummer: this.nummer(), einordnung: this.einordnung()?.id }] },
      });
      this.fertig();
    } catch (fehler) {
      this.ueberholt(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
      this.offene.ladeNeu();
    }
  }

  protected fertig() {
    this.fehler.set(undefined);
    this.offen.set(false);
    this.veraltet.emit();
    // Der angetippte Knopf verschwindet.
    this.ueberschrift().nativeElement.focus();
  }

  protected ueberholt(grund: Angabe) {
    this.fehler.set(grund);
    this.offen.set(false);
    this.veraltet.emit();
  }
}
