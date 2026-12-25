import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding, outputBinding } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { NotizAbschnitt } from './notiz-abschnitt';

describe('NotizAbschnitt', () => {
  async function starte() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const entfernt: boolean[] = [];
    const ansicht = TestBed.createComponent(NotizAbschnitt, {
      bindings: [
        inputBinding('nummer', () => 7),
        inputBinding('loeschbar', () => true),
        inputBinding('text', () => 'Der Brief liegt im Tresor.'),
        outputBinding<boolean>('entfernt', (wert) => entfernt.push(wert)),
      ],
    });
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === name)!.click();
      ansicht.detectChanges();
    };
    return { ansicht, seite, entfernt, http: TestBed.inject(HttpTestingController), klicke };
  }

  it('schickt beim Ändern mit, wie die Notiz vorher lautete', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Text ändern');
    const feld = seite.querySelector('textarea')!;
    expect(feld.value).toBe('Der Brief liegt im Tresor.');
    feld.value = 'Der Brief liegt bei der Bank.';
    await klicke('Speichern');
    const anfrage = http.expectOne({ method: 'PUT', url: '/api/notizen/7' });
    expect(anfrage.request.body).toEqual({
      bisher: 'Der Brief liegt im Tresor.',
      text: 'Der Brief liegt bei der Bank.',
    });
    anfrage.flush(null);
    await new Promise((weiter) => setTimeout(weiter));
    await ansicht.whenStable();
    expect(seite.querySelector('textarea')).toBeNull();
    expect(seite.textContent).toContain('Gespeichert.');
  });

  it('holt eine gelöschte Notiz wieder zurück', async () => {
    const { ansicht, seite, entfernt, http, klicke } = await starte();
    await klicke('Notiz löschen');
    http.expectOne({ method: 'DELETE', url: '/api/dokumente/7' }).flush(null);
    await new Promise((weiter) => setTimeout(weiter));
    await ansicht.whenStable();
    expect(seite.textContent).not.toContain('Tresor');
    await klicke('Rückgängig machen');
    http.expectOne({ method: 'POST', url: '/api/papierkorb/7/wiederherstellung' }).flush(null);
    await new Promise((weiter) => setTimeout(weiter));
    await ansicht.whenStable();
    expect(seite.textContent).toContain('Tresor');
    expect(entfernt).toEqual([true, false]);
  });
});
