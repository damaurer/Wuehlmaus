import { Component, ElementRef, inject, input, signal } from '@angular/core';
import { fehlertext } from '../api/api';

/**
 * Schickt ein Formular ab: `<form [app-formular]="speichere">` mit `app-eingabe` und einem Knopf.
 *
 * Pflichtfelder und Längen prüft der Browser. Danach bekommt `speichere` die Werte nach dem Namen
 * der Felder. Klappt es, wird das Formular geleert, sonst steht der Grund über dem Knopf.
 */
@Component({
  selector: 'form[app-formular]',
  template: `
    <ng-content />
    <div role="alert">
      @if (fehler()) {
        <p>{{ fehler() }}</p>
      }
    </div>
    <ng-content select="button" />
  `,
  styleUrl: './formular.css',
  host: { '(submit)': 'schickeAb($event)', '[attr.aria-busy]': 'laeuft()' },
})
export class Formular {
  readonly speichere = input.required<(werte: Record<string, string>) => Promise<void>>({
    alias: 'app-formular',
  });

  private readonly form = inject<ElementRef<HTMLFormElement>>(ElementRef).nativeElement;

  protected readonly laeuft = signal(false);
  protected readonly fehler = signal('');

  protected async schickeAb(ereignis: Event) {
    ereignis.preventDefault();
    if (this.laeuft()) {
      return;
    }
    this.laeuft.set(true);
    this.fehler.set('');
    try {
      const werte = [...new FormData(this.form)].map(([name, wert]) => [name, String(wert)]);
      await this.speichere()(Object.fromEntries(werte));
      this.form.reset();
    } catch (fehler) {
      this.fehler.set(fehlertext(fehler));
    } finally {
      this.laeuft.set(false);
    }
  }
}
