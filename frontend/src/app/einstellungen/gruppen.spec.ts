import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Gruppen } from './gruppen';

describe('Gruppen', () => {
  const erika = { id: 'e', name: 'Erika' };
  const max = { id: 'm', name: 'Max' };
  const lina = { id: 'l', name: 'Lina' };
  const eltern = { id: 'g', name: 'Eltern', mitglieder: [erika, max] };

  async function starte(gruppen = [eltern]) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Gruppen);
    ansicht.detectChanges();
    http.expectOne('/api/gruppen').flush(gruppen);
    http.expectOne('/api/personen/namen').flush([erika, lina, max]);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name)!
        .click();
      await ansicht.whenStable();
    };
    const kreuz = (id: string) => seite.querySelector<HTMLInputElement>(`input[name=${id}]`)!;
    return { ansicht, seite, http, klicke, kreuz };
  }

  it('legt eine Gruppe mit den angekreuzten Personen an', async () => {
    const { seite, http, klicke, kreuz } = await starte([]);
    expect(seite.textContent).toContain('Es gibt noch keine Gruppe');
    await klicke('Gruppe anlegen');
    kreuz('name').value = 'Kinder';
    kreuz('l').click();
    await klicke('Gruppe speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/gruppen' }).request.body).toEqual({
      name: 'Kinder',
      mitglieder: ['l'],
    });
  });

  it('schickt beim Ändern nur, wer dazukommt und wer geht', async () => {
    const { ansicht, seite, http, klicke, kreuz } = await starte();
    expect(seite.querySelector('li')?.textContent).toContain('Erika und Max');
    await klicke('Gruppe Eltern ändern');
    expect([kreuz('e').checked, kreuz('l').checked, kreuz('m').checked]).toEqual([
      true,
      false,
      true,
    ]);
    kreuz('m').click();
    kreuz('l').click();
    await klicke('Gruppe speichern');
    const aufruf = http.expectOne({ method: 'PUT', url: '/api/gruppen/g' });
    expect(aufruf.request.body).toEqual({ name: 'Eltern', dazu: ['l'], weg: ['m'] });
    aufruf.flush(null);
    await vi.waitFor(() => {
      ansicht.detectChanges();
      http.expectOne('/api/gruppen').flush([{ ...eltern, mitglieder: [erika, lina] }]);
    });
    await ansicht.whenStable();
    expect(seite.querySelector('li')?.textContent).toContain('Erika und Lina');
    expect(seite.querySelector('form')).toBeNull();
  });

  it('nennt den Grund, wenn sich eine Gruppe nicht löschen lässt', async () => {
    const { ansicht, seite, http, klicke } = await starte();
    await klicke('Gruppe Eltern löschen');
    http
      .expectOne({ method: 'DELETE', url: '/api/gruppen/g' })
      .flush(
        { text: { schluessel: 'gruppen.fehler.inVerwendung', werte: {} } },
        { status: 409, statusText: 'Conflict' },
      );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=status]')?.textContent).toContain('gelten noch');
    });
    expect(seite.querySelectorAll('li')).toHaveLength(1);
  });
});
