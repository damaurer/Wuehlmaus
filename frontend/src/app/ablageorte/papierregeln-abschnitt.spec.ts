import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { PapierregelnAbschnitt } from './papierregeln-abschnitt';

describe('PapierregelnAbschnitt', () => {
  const steuern = { id: 'r1', ortId: 'o', kategorie: 'Steuern', besitz: 'ALLE', jahr: 2026 };
  const bank = { id: 'r2', ortId: 'o', kategorie: 'Bank', besitz: 'PERSON', person: 'Erika' };
  const woanders = { id: 'r3', ortId: 'x', kategorie: 'Auto', besitz: 'GEMEINSAM' };

  async function starte() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ort = signal({ id: 'o', name: 'Ordner 5', art: 'ORDNER' as const });
    const ansicht = TestBed.createComponent(PapierregelnAbschnitt, {
      bindings: [inputBinding('ort', ort)],
    });
    ansicht.detectChanges();
    http.expectOne('/api/papierregeln').flush([steuern, bank, woanders]);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) => [k.getAttribute('aria-label'), k.textContent?.trim()].includes(name))!
        .click();
      await new Promise((weiter) => setTimeout(weiter));
      ansicht.detectChanges();
    };
    return { ansicht, seite, http, klicke, ort };
  }

  it('nennt nur, was hierher gehört, und entfernt es', async () => {
    const { seite, http, klicke } = await starte();
    expect([...seite.querySelectorAll('li bdi')].map((r) => r.textContent)).toEqual([
      'Steuern 2026',
      'Bank, Erika',
    ]);
    await klicke('Entfernen: Bank, Erika');
    http.expectOne({ method: 'POST', url: '/api/papierregeln/r2/entfernung' }).flush(null);
    await vi.waitFor(() => http.expectOne('/api/papierregeln').flush([steuern]));
  });

  it('fragt nach, wenn etwas bisher woandershin gehört', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Regel hinzufügen');
    http.expectOne('/api/kategorien').flush(['Auto', 'Bank']);
    http.expectOne('/api/personen/namen').flush([{ id: 'p2', name: 'Max' }]);
    await ansicht.whenStable();
    ansicht.detectChanges();
    seite.querySelector<HTMLSelectElement>('select[name=kategorie]')!.value = 'Auto';
    seite.querySelector<HTMLSelectElement>('select[name=besitz]')!.value = 'p2';
    seite.querySelector<HTMLInputElement>('input[name=jahr]')!.value = '2026';
    await klicke('Regel speichern');
    const regel = { ort: 'o', kategorie: 'Auto', besitz: 'PERSON', person: 'p2', jahr: 2026 };
    const aufruf = { method: 'POST', url: '/api/papierregeln' };
    const erster = http.expectOne(aufruf);
    expect(JSON.parse(JSON.stringify(erster.request.body))).toEqual(regel);
    erster.flush(
      { text: { schluessel: 'papierregel.fehler.gibtEsSchon', werte: { ort: 'Keller' } } },
      { status: 409, statusText: 'Conflict' },
    );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('form [role=alert]')?.textContent).toContain('nach „Keller“');
    });
    await klicke('Künftig hierher');
    expect(http.expectOne(aufruf).request.body).toEqual({ ...regel, ersetzen: true });
  });

  it('bleibt offen, wenn die Liste der Orte neu lädt', async () => {
    const { ansicht, seite, klicke, ort } = await starte();
    await klicke('Regel hinzufügen');
    ort.update((bisher) => ({ ...bisher }));
    ansicht.detectChanges();
    expect(seite.querySelector('form')).not.toBeNull();
    ort.update((bisher) => ({ ...bisher, id: 'x' }));
    ansicht.detectChanges();
    expect(seite.querySelector('form')).toBeNull();
  });
});
