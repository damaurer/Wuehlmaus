import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { Quellen } from './quellen';

describe('Quellen', () => {
  const erika = { id: 'e', name: 'Erika' };
  const grund = { besitz: 'INHALT', aktiv: true, dokumente: 0, neu: 0, gescheitert: 0 };
  const eingang = { ...grund, id: 'q1', art: 'EINGANG', name: 'Eingang' };
  const scanner = {
    ...grund,
    id: 'q2',
    art: 'EINGANGSORDNER',
    name: 'Scanner von Erika',
    pfad: 'Eingang/Scanner von Erika',
    besitz: 'PERSON',
    person: erika,
    nachgesehenAm: '2026-01-02T10:00:00Z',
    dokumente: 12,
    neu: 3,
    gescheitert: 2,
  };
  const downloads = {
    ...grund,
    id: 'q3',
    art: 'ORDNER',
    name: 'Downloads',
    pfad: 'pc/downloads',
    problem: { schluessel: 'quellen.problem.nichtLesbar', werte: {} },
  };

  const postfach = {
    ...grund,
    id: 'q4',
    art: 'POSTFACH',
    name: 'erika@example.org',
    besitz: 'PERSON',
    person: erika,
  };
  const angaben = {
    id: 'q4',
    adresse: 'erika@example.org',
    rechner: 'imap.example.org',
    port: 993,
    verschluesselung: 'TLS',
    benutzer: 'erika@example.org',
    nurFuerMich: true,
    senden: false,
    laeuft: false,
    zuGross: 0,
    uebersprungen: 3,
    aeltere: {
      bis: '2024-03-09T10:00:00Z',
      fertig: false,
      angehalten: false,
      gesehen: 3400,
      gesamt: 10000,
      dokumente: 12,
    },
  };

  async function starte(
    rolle = 'VERWALTER',
    ich = 'e',
    eigene = { moeglich: true, postfaecher: [] as object[] },
  ) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: Anmeldung, useValue: { person: signal({ ...erika, id: ich, rolle }) } },
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Quellen);
    ansicht.detectChanges();
    http
      .expectOne('/api/quellen')
      .flush([eingang, scanner, downloads, ...(eigene.postfaecher.length ? [postfach] : [])]);
    http.expectOne('/api/personen/namen').flush([erika]);
    http.expectOne('/api/postfaecher').flush(eigene);
    await ansicht.whenStable();
    const seite = ansicht.nativeElement as HTMLElement;
    const klicke = async (name: string) => {
      [...seite.querySelectorAll('button')]
        .find((k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name)!
        .click();
      ansicht.detectChanges();
      await Promise.resolve();
    };
    const zeilen = () =>
      [...seite.querySelectorAll('li')].map((z) => z.textContent!.replace(/\s+/g, ' ').trim());
    const feld = (name: string) =>
      seite.querySelector<HTMLInputElement | HTMLSelectElement>(`[name=${name}]`)!;
    return { ansicht, seite, http, klicke, zeilen, feld };
  }

  it('zeigen je Quelle, was ankam und was fehlt', async () => {
    const { seite, zeilen } = await starte();
    const [erste, zweite, dritte] = zeilen();
    expect(erste).toContain('Noch kein Dokument');
    expect(erste).toContain('Noch nicht nachgesehen');
    expect(zweite).toContain('Ordner in der Ablage: Eingang/Scanner von Erika');
    expect(zweite).toContain('Alles gehört Erika.');
    expect(zweite).toContain('12 Dokumente, neu in 30 Tagen: 3');
    expect(zweite).toContain('Zuletzt nachgesehen: 2. Januar 2026');
    expect(zweite).not.toContain('Gezählt sind nur');
    expect(seite.querySelector('li a')?.getAttribute('href')).toBe('/dokumente/einlesen');
    expect(dritte).toContain('Gestört');
    expect(dritte).toContain('Dieser Ordner fehlt oder lässt sich nicht lesen.');
  });

  it('lassen nur den Verwalter etwas ändern', async () => {
    const { seite } = await starte('MITGLIED');
    expect([...seite.querySelectorAll('input, button')].map((e) => e.textContent!.trim())).toEqual([
      'Postfach verbinden',
    ]);
    expect(seite.textContent).toContain('alles andere richtet der Verwalter ein');
  });

  it('sagen dem Verwalter, dass er bei der Quelle einer anderen Person nicht alles sieht', async () => {
    const { zeilen } = await starte('VERWALTER', 'v');
    expect(zeilen()[1]).toContain('sieht bis zum Einordnen nur Erika.');
  });

  it('legen einen Ordner für den Scanner einer Person an', async () => {
    const { http, klicke, feld } = await starte();
    await klicke('Quelle hinzufügen');
    feld('name').value = 'Fax';
    feld('besitz').value = 'e';
    await klicke('Quelle speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/quellen' }).request.body).toEqual({
      art: 'EINGANGSORDNER',
      name: 'Fax',
      besitz: 'PERSON',
      person: 'e',
    });
  });

  it('nehmen einen vorhandenen Ordner, den man Ebene für Ebene aussucht', async () => {
    const { ansicht, seite, http, klicke, feld } = await starte();
    await klicke('Quelle hinzufügen');
    seite.querySelectorAll<HTMLInputElement>('input[type=radio]')[1].click();
    const beantworte = async (pfad: string, unterordner: object[]) => {
      ansicht.detectChanges();
      http
        .expectOne((a) => a.url === '/api/quellen/ordner' && a.params.get('pfad') === pfad)
        .flush({ eingestellt: true, unterordner });
      await ansicht.whenStable();
    };
    await beantworte('', [{ name: 'pc', pfad: 'pc' }]);
    await klicke('pc');
    await beantworte('pc', [{ name: 'scans', pfad: 'pc/scans' }]);
    await klicke('scans');
    await beantworte('pc/scans', []);
    expect(seite.textContent).toContain('Ausgewählt: pc/scans');
    await klicke('Eine Ebene höher');
    await beantworte('pc', [{ name: 'scans', pfad: 'pc/scans' }]);
    feld('name').value = 'PC';
    await klicke('Quelle speichern');
    expect(http.expectOne({ method: 'POST', url: '/api/quellen' }).request.body).toEqual({
      art: 'ORDNER',
      name: 'PC',
      pfad: 'pc',
      besitz: 'INHALT',
    });
  });

  it('verbinden ein Postfach erst, wenn feststeht, wer die Dokumente sieht', async () => {
    const { ansicht, seite, http, klicke, feld } = await starte('MITGLIED');
    await klicke('Postfach verbinden');
    const wahl = [...seite.querySelectorAll<HTMLInputElement>('[name=sicht]')];
    expect(wahl.map(({ checked, required }) => [checked, required])).toEqual([
      [false, true],
      [false, true],
    ]);
    feld('adresse').value = 'erika@example.org';
    feld('passwort').value = 'geheim';
    wahl[0].click();
    const absenden = 'Anmelden und verbinden';
    await klicke(absenden);
    const erster = http.expectOne({ method: 'POST', url: '/api/postfaecher' });
    const inhalt = { adresse: 'erika@example.org', passwort: 'geheim', nurFuerMich: true };
    expect(erster.request.body).toEqual(inhalt);

    // Kennt die Wühlmaus den Server nicht, fragt sie gleich danach.
    erster.flush(
      { text: { schluessel: 'postfach.fehler.serverUnbekannt', werte: {} } },
      { status: 400, statusText: 'Fehler' },
    );
    await vi.waitFor(() => expect(seite.textContent).toContain('Trage ihn selbst ein'));
    feld('rechner').value = 'imap.example.org';
    await klicke(absenden);
    const zweiter = http.expectOne({ method: 'POST', url: '/api/postfaecher' });
    expect(zweiter.request.body).toEqual({
      ...inhalt,
      rechner: 'imap.example.org',
      port: 993,
      verschluesselung: 'TLS',
      benutzer: '',
    });
    zweiter.flush(null);
    await vi.waitFor(() =>
      expect(seite.querySelector('[role=status]')?.textContent).toContain('ist verbunden'),
    );
  });

  it('zeigen, wie weit ältere E-Mails gelesen sind, und halten das an', async () => {
    const { ansicht, seite, http, klicke, zeilen } = await starte('MITGLIED', 'e', {
      moeglich: true,
      postfaecher: [angaben],
    });
    expect(zeilen()[3]).toContain(
      'gelesen zurück bis 9. März 2024, 3.400 von etwa 10.000. Bisher kamen daraus 12 Dokumente.',
    );
    await klicke('Ältere E-Mails anhalten für erika@example.org');
    const anfrage = http.expectOne({ method: 'PUT', url: '/api/postfaecher/q4/aeltere' });
    expect(anfrage.request.body).toEqual({ angehalten: true });
    anfrage.flush(null);
    const neu = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne('/api/postfaecher');
    });
    neu.flush({
      moeglich: true,
      postfaecher: [{ ...angaben, aeltere: { ...angaben.aeltere, angehalten: true } }],
    });
    http.expectOne('/api/quellen').flush([postfach]);
    await ansicht.whenStable();
    expect(seite.querySelector('[role=status]')?.textContent).toContain('sind angehalten');
    expect(zeilen()[0]).toContain('Ältere fortsetzen');
  });

  it('lassen jeder Person ihr Postfach abrufen, abschalten und trennen', async () => {
    const { ansicht, seite, http, klicke, zeilen } = await starte('MITGLIED', 'e', {
      moeglich: true,
      postfaecher: [angaben],
    });
    expect(zeilen()[3]).toContain('Dokumente daraus siehst nur du.');
    expect(zeilen()[3]).toContain('3 E-Mails übersprungen');
    expect(
      [...seite.querySelectorAll('app-postfach-abschnitt a')].map((a) => a.getAttribute('href')),
    ).toEqual(['/eingang', '/quellen/uebersprungen?postfach=q4']);
    expect(
      [...seite.querySelectorAll('[role=switch]')].map((e) => e.getAttribute('aria-label')),
    ).toEqual(['Quelle erika@example.org einschalten', 'Senden erlauben mit erika@example.org']);
    await klicke('erika@example.org jetzt abrufen');
    http.expectOne({ method: 'POST', url: '/api/postfaecher/q4/abruf' }).flush(null);

    await klicke('erika@example.org trennen');
    http.expectNone({ method: 'DELETE' });
    expect(zeilen()[3]).toContain('Was schon im Archiv ist, bleibt dort.');
    await klicke('Postfach trennen');
    http.expectOne({ method: 'DELETE', url: '/api/postfaecher/q4' }).flush(null);
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=status]')?.textContent).toContain('ist getrennt');
    });
  });

  it('erlauben das Senden und fragen nach dem Server, wenn ihn die Wühlmaus nicht kennt', async () => {
    const { ansicht, seite, http, klicke, feld } = await starte('MITGLIED', 'e', {
      moeglich: true,
      postfaecher: [angaben],
    });
    const adresse = '/api/postfaecher/q4/senden';
    const schalter = seite.querySelectorAll<HTMLInputElement>('[role=switch]')[1];
    schalter.click();
    const erster = http.expectOne({ method: 'PUT', url: adresse });
    expect(erster.request.body).toEqual({ erlaubt: true });
    erster.flush(
      { text: { schluessel: 'postfach.fehler.sendeserverUnbekannt', werte: {} } },
      { status: 400, statusText: 'Fehler' },
    );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.textContent).toContain('unter SMTP oder Postausgang');
      expect(feld('rechner')).not.toBeNull();
    });
    expect(schalter.checked).toBe(false);

    feld('rechner').value = 'smtp.example.org';
    feld('verschluesselung').value = 'STARTTLS';
    feld('port').value = '587';
    await klicke('Anmelden und erlauben');
    const zweiter = http.expectOne({ method: 'PUT', url: adresse });
    expect(zweiter.request.body).toEqual({
      erlaubt: true,
      rechner: 'smtp.example.org',
      port: 587,
      verschluesselung: 'STARTTLS',
      benutzer: '',
    });
    zweiter.flush(null);
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(seite.querySelector('[role=status]')?.textContent).toContain(
        'kannst du jetzt E-Mails verschicken',
      );
    });
  });

  it('sagen, wenn das Abholen von E-Mails abgeschaltet ist', async () => {
    const { seite } = await starte('MITGLIED', 'e', { moeglich: false, postfaecher: [] });
    expect(seite.querySelectorAll('button')).toHaveLength(0);
    expect(seite.textContent).toContain('WUEHLMAUS_ABHOLER=1');
  });

  it('stellen den Schalter zurück, wenn das Abschalten scheitert', async () => {
    const { ansicht, seite, http } = await starte();
    const schalter = seite.querySelectorAll<HTMLInputElement>('[role=switch]')[1];
    schalter.click();
    const aufruf = http.expectOne({ method: 'PUT', url: '/api/quellen/q2/aktiv' });
    expect(aufruf.request.body).toEqual({ aktiv: false });
    aufruf.flush(null, { status: 500, statusText: 'Fehler' });
    await vi.waitFor(() => expect(schalter.checked).toBe(true));
    ansicht.detectChanges();
    expect(seite.querySelector('[role=status]')?.textContent).not.toBe('');
  });

  it('ändern Name und Besitzer, beim Eingang geht das nicht', async () => {
    const { seite, http, klicke, feld } = await starte();
    expect(seite.querySelectorAll('li')[0].querySelector('button')).toBeNull();
    await klicke('Quelle Scanner von Erika ändern');
    expect([feld('name').value, feld('besitz').value]).toEqual(['Scanner von Erika', 'e']);
    feld('besitz').value = 'GEMEINSAM';
    await klicke('Quelle speichern');
    expect(http.expectOne({ method: 'PUT', url: '/api/quellen/q2' }).request.body).toEqual({
      name: 'Scanner von Erika',
      besitz: 'GEMEINSAM',
    });
  });
});
