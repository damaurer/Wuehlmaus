import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  type ElementRef,
  Injector,
  afterNextRender,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Gruppe = components['schemas']['Gruppe'];

/** Personen zu Gruppen zusammenfassen, nur für den Verwalter. */
@Component({
  selector: 'app-gruppen',
  imports: [Eingabe, Formular, Knopf, NgTemplateOutlet],
  templateUrl: './gruppen.html',
  styleUrl: './abschnitt.css',
})
export class Gruppen {
  protected readonly t = inject(Texte).t;
  protected readonly aufzaehlung = inject(Texte).aufzaehlung;
  private readonly aenderung = inject(Aenderung);
  private readonly injector = inject(Injector);
  protected readonly gruppen = lies('/api/gruppen');
  protected readonly personen = lies('/api/personen/namen');

  /** Welches Formular offen ist: die Id einer Gruppe oder `neu`. */
  protected readonly offen = signal('');
  protected readonly meldung = signal<Angabe | undefined>(undefined);
  private readonly status = viewChild.required<ElementRef<HTMLElement>>('status');

  /** Personen kamen dazu oder haben sich geändert. */
  aktualisiere() {
    this.gruppen.reload();
    this.personen.reload();
  }

  protected oeffne(formular: string) {
    this.meldung.set(undefined);
    this.offen.update((bisher) => (bisher === formular ? '' : formular));
  }

  protected gehoertDazu(gruppe: Gruppe, person: string) {
    return gruppe.mitglieder.some(({ id }) => id === person);
  }

  protected namen(gruppe: Gruppe) {
    return gruppe.mitglieder.map(({ name }) => name);
  }

  // Jede Person hat ihr eigenes Feld, das nur mitkommt, wenn es angekreuzt ist.
  protected readonly legeAn = async ({ name, ...gewaehlt }: Record<string, string>) => {
    await this.aenderung.sende('post', '/api/gruppen', {
      inhalt: { name, mitglieder: Object.keys(gewaehlt) },
    });
    this.fertig(angabe('gruppen.angelegt', { name }));
  };

  protected speichere(gruppe: Gruppe) {
    return async ({ name, ...gewaehlt }: Record<string, string>) => {
      const zurWahl = (this.personen.value() ?? []).map(({ id }) => id);
      const vorher = gruppe.mitglieder.map(({ id }) => id);
      const nachher = Object.keys(gewaehlt);
      await this.aenderung.sende('put', '/api/gruppen/{id}', {
        pfad: { id: gruppe.id },
        inhalt: {
          name,
          dazu: nachher.filter((id) => !vorher.includes(id)),
          // Wer im Formular fehlte, ließ sich auch nicht abwählen.
          weg: vorher.filter((id) => zurWahl.includes(id) && !nachher.includes(id)),
        },
      });
      this.fertig(angabe('gruppen.geaendert', { name }));
    };
  }

  protected async loesche({ id, name }: Gruppe) {
    try {
      await this.aenderung.sende('delete', '/api/gruppen/{id}', { pfad: { id } });
      this.fertig(angabe('gruppen.geloescht', { name }));
    } catch (fehler) {
      this.zeige(fehlertext(fehler));
    }
  }

  private fertig(meldung: Angabe) {
    this.offen.set('');
    this.zeige(meldung);
    this.gruppen.reload();
  }

  /** Mit dem Fokus, denn das Formular oder die Gruppe verschwindet oft samt dem Knopf. */
  private zeige(meldung: Angabe) {
    this.meldung.set(meldung);
    // Leer ist sie ausgeblendet und nimmt keinen Fokus an.
    afterNextRender(() => this.status().nativeElement.focus(), { injector: this.injector });
  }
}
