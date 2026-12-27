import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { ausFenster } from './dateisammler';
import { Hochladen } from './hochladen';
import { Hochladestand } from './hochladestand';

const ANFANG = '/api/hochladungen';
const LEER = {
  offen: 0,
  inArbeit: 0,
  neu: 0,
  schonDa: 0,
  hilfsdateien: 0,
  anzahlProbleme: 0,
  probleme: [],
};
const fund = (pfad: string, inhalt = '0123456789') => ({
  pfad,
  datei: new File([inhalt], pfad.split('/').at(-1)!, { lastModified: 1 }),
});

describe('Hochladen', () => {
  let http: HttpTestingController;
  let hochladen: Hochladen;
  const person = signal<{ id: string } | undefined>({ id: 'erika' });

  beforeEach(() => {
    vi.useFakeTimers();
    person.set({ id: 'erika' });
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: Anmeldung, useValue: { person } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    hochladen = TestBed.inject(Hochladen);
    TestBed.tick();
  });
  afterEach(() => vi.useRealTimers());

  /** Alles, was ohne weitere Antwort geschehen kann. */
  const ruhe = () => vi.advanceTimersByTimeAsync(0);

  async function anfaenge() {
    await ruhe();
    return http.match(ANFANG);
  }

  async function stueck(id: string, ab: number) {
    await ruhe();
    return http.expectOne(`${ANFANG}/${id}/inhalt?ab=${ab}`);
  }

  async function ende(stand: object) {
    await ruhe();
    http.expectOne(({ url }) => url.startsWith(`${ANFANG}/stapel/`)).flush({ ...LEER, ...stand });
    await ruhe();
  }

  it('überträgt ein Stück nach dem anderen und beginnt dort, wo das Backend steht', async () => {
    void hochladen.nimm([fund('Ordner/a.pdf')]);
    const [anfang] = await anfaenge();
    expect(anfang.request.body).toMatchObject({ name: 'Ordner/a.pdf', groesse: 10 });
    expect(anfang.request.body.stapel).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/,
    );
    anfang.flush({ id: 'a', empfangen: 4, stueck: 4 });
    const erstes = await stueck('a', 4);
    expect(new TextDecoder().decode(erstes.request.body)).toBe('4567');
    expect(hochladen.bytesDa()).toBe(4);
    erstes.flush({ empfangen: 8 });
    (await stueck('a', 8)).flush({ empfangen: 10 });
    await ende({ inArbeit: 1 });
    expect(hochladen.phase()).toBe('verarbeitet');
    await vi.advanceTimersByTimeAsync(2_000);
    await ende({ neu: 1 });
    expect(hochladen.phase()).toBe('fertig');
    expect(hochladen.stand()?.neu).toBe(1);
    expect([hochladen.erledigt(), hochladen.bytesDa()]).toEqual([1, 10]);
  });

  it('sendet nach einem Abriss dasselbe Stück noch einmal', async () => {
    void hochladen.nimm([fund('a.pdf')]);
    (await anfaenge())[0].flush({ id: 'a', empfangen: 0, stueck: 20 });
    (await stueck('a', 0)).error(new ProgressEvent('error'));
    await ruhe();
    expect(hochladen.unterbrochen()).toBe(true);
    await vi.advanceTimersByTimeAsync(1_000);
    (await stueck('a', 0)).flush(
      { text: { schluessel: 'hochladen.fehler.laeuftNoch', werte: {} } },
      { status: 409, statusText: '' },
    );
    await vi.advanceTimersByTimeAsync(2_000);
    (await stueck('a', 0)).flush({ empfangen: 10 });
    await ruhe();
    expect(hochladen.unterbrochen()).toBe(false);
    await ende({ neu: 1 });
    expect(hochladen.anzahlProbleme()).toBe(0);
  });

  it('beginnt von vorn, wenn das Backend die Datei nicht mehr kennt', async () => {
    void hochladen.nimm([fund('a.pdf')]);
    (await anfaenge())[0].flush({ id: 'a', empfangen: 0, stueck: 20 });
    (await stueck('a', 0)).flush(null, { status: 404, statusText: '' });
    (await anfaenge())[0].flush({ id: 'b', empfangen: 0, stueck: 20 });
    (await stueck('b', 0)).flush({ empfangen: 10 });
    await ende({ neu: 1 });
    expect(hochladen.anzahlProbleme()).toBe(0);
  });

  it('schickt höchstens drei zugleich, und eine abgelehnte hält die übrigen nicht auf', async () => {
    void hochladen.nimm([1, 2, 3, 4].map((nr) => fund(`${nr}.pdf`)));
    const erste = await anfaenge();
    expect(erste).toHaveLength(3);
    erste[0].flush(
      { text: { schluessel: 'hochladen.fehler.keinPlatz', werte: {} } },
      { status: 507, statusText: '' },
    );
    const vierte = await anfaenge();
    expect(vierte).toHaveLength(1);
    [...erste.slice(1), ...vierte].forEach((a) => a.flush({ empfangen: 0, stueck: 20 }));
    await ende({ neu: 3 });
    expect(hochladen.probleme().map(({ name }) => name)).toEqual(['1.pdf']);

    const ansicht = TestBed.createComponent(Hochladestand);
    ansicht.detectChanges();
    const text = ansicht.nativeElement.textContent;
    expect(text).toContain('3 neue Dokumente.');
    expect(text).toContain('1 Datei kam nicht an');
    expect(text).toContain('nicht mehr genug Platz');
  });

  it('gibt gleichnamigen Dateien verschiedene Kennungen', async () => {
    void hochladen.nimm([fund('a.pdf'), fund('a.pdf')]);
    const kennungen = (await anfaenge()).map(({ request }) => request.body.kennung);
    expect(new Set(kennungen).size).toBe(2);
  });

  it('hält beim Abbrechen an und lässt das Backend den Rest verwerfen', async () => {
    void hochladen.nimm([fund('a.pdf')]);
    (await anfaenge())[0].flush({ id: 'a', empfangen: 0, stueck: 4 });
    const erstes = await stueck('a', 0);
    hochladen.brichAb();
    expect(erstes.cancelled).toBe(true);
    await ruhe();
    http.expectOne(({ method }) => method === 'DELETE').flush(null);
    await ende({});
    expect(hochladen.phase()).toBe('fertig');
    expect(hochladen.anzahlProbleme()).toBe(0);
  });

  it('überträgt nichts unter einem anderen Konto weiter', async () => {
    void hochladen.nimm([fund('a.pdf')]);
    (await anfaenge())[0].flush({ id: 'a', empfangen: 0, stueck: 4 });
    const erstes = await stueck('a', 0);
    person.set({ id: 'max' });
    TestBed.tick();
    expect(erstes.cancelled).toBe(true);
    expect(hochladen.phase()).toBe('ruht');
    await ruhe();
    http.expectOne(({ method }) => method === 'DELETE').flush(null);
    await vi.advanceTimersByTimeAsync(5_000);
    http.verify();
  });
});

describe('ausFenster', () => {
  it('findet alles in Ordnern, auch wenn der Browser es in Teilen liefert', async () => {
    const datei = (pfad: string) => ({
      isDirectory: false,
      fullPath: pfad,
      file: (da: (datei: File) => void) => da(new File(['x'], pfad)),
    });
    const ordner = (pfad: string, ...teile: object[][]) => ({
      isDirectory: true,
      fullPath: pfad,
      createReader: () => ({
        readEntries: (da: (teil: object[]) => void) => da(teile.shift() ?? []),
      }),
    });
    const gezogen = {
      items: [
        {
          kind: 'file',
          getAsFile: () => null,
          webkitGetAsEntry: () =>
            ordner('/A', [datei('/A/1')], [ordner('/A/B', [datei('/A/B/2')]), datei('/A/3')]),
        },
        { kind: 'file', getAsFile: () => new File(['x'], '4'), webkitGetAsEntry: () => null },
        { kind: 'string', getAsFile: () => null, webkitGetAsEntry: () => null },
      ],
    } as unknown as DataTransfer;
    expect((await ausFenster(gezogen)).map(({ pfad }) => pfad)).toEqual([
      'A/1',
      'A/B/2',
      'A/3',
      '4',
    ]);
  });
});
