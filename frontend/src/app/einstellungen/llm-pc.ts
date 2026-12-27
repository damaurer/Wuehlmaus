import { HttpClient } from '@angular/common/http';
import { Component, computed, effect, inject, linkedSignal, output, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Aenderung, fehlertext, lies } from '../api/api';
import type { components } from '../api/beschreibung';
import { Eingabe } from '../bausteine/eingabe';
import { Formular } from '../bausteine/formular';
import { Knopf } from '../bausteine/knopf';
import { type Angabe, Texte, angabe } from '../sprache/texte';

type Versuch = components['schemas']['Versuch'];

/** So oft kommt der Stand eines laufenden Versuchs neu. */
const NACHSEHEN = 2_000;

/** Bis der Verwalter etwas anderes eingibt. */
const VORSCHLAG = {
  mac: '',
  hoechstensMinuten: 3,
  abDokumenten: 10,
  taeglichUm: '18:00',
  ruheVon: '22:00',
  ruheBis: '07:00',
  nachlaufMinuten: 15,
};

/** Was der PC bekommt, damit er nicht mitten in einer Antwort einschläft. Liegt in `public/llm-pc`. */
const PROGRAMME = {
  windows: {
    datei: 'wuehlmaus-wachhalten.ps1',
    befehl: 'powershell -ExecutionPolicy Bypass -File .\\wuehlmaus-wachhalten.ps1 -Einrichten',
    vorspann: '\uFEFF', // Ohne das hält Windows PowerShell die Umlaute für etwas anderes.
  },
  linux: {
    datei: 'wuehlmaus-wachhalten.sh',
    befehl: 'sudo bash wuehlmaus-wachhalten.sh einrichten',
    vorspann: '',
  },
};
type System = keyof typeof PROGRAMME;

/** Wie der PC mit dem LLM geweckt wird, nur für den Verwalter. */
@Component({
  selector: 'app-llm-pc',
  imports: [Eingabe, Formular, Knopf],
  templateUrl: './llm-pc.html',
  styleUrls: ['./abschnitt.css', './llm-pc.css'],
})
export class LlmPc {
  private readonly texte = inject(Texte);
  protected readonly t = this.texte.t;
  private readonly aenderung = inject(Aenderung);
  private readonly http = inject(HttpClient);
  protected readonly stand = lies('/api/llm/wecken');

  /** Das Wecken wurde eingestellt, entfernt oder probiert. */
  readonly geaendert = output();

  protected readonly beispiel = '3C:7C:3F:12:A4:9E';
  protected readonly offen = signal(false);
  protected readonly entfernen = signal(false);
  protected readonly meldung = signal<Angabe | undefined>(undefined);

  protected readonly adresse = location.origin;
  /** Unter dieser Adresse fände der PC nur sich selbst. */
  protected readonly nurHier = /^(localhost|127\..*|\[::1\])$/.test(location.hostname);
  protected readonly systeme = Object.keys(PROGRAMME) as System[];
  protected readonly geladen = signal<System | undefined>(undefined);
  protected readonly programm = computed(() => {
    const system = this.geladen();
    return system && PROGRAMME[system];
  });

  protected readonly angaben = computed(() =>
    this.stand.hasValue() ? this.stand.value().angaben : undefined,
  );
  protected readonly laeuft = computed(
    () => this.stand.hasValue() && this.stand.value().letzter?.ergebnis === 'LAEUFT',
  );
  /** Was im Formular steht, bevor jemand etwas ändert. */
  protected readonly vorgabe = computed(() => {
    const { taeglichUm, ruheVon, ruheBis, abDokumenten, nachlaufMinuten, ...fest } =
      this.angaben() ?? VORSCHLAG;
    return {
      ...fest,
      abDokumenten: abDokumenten ?? VORSCHLAG.abDokumenten,
      taeglichUm: taeglichUm ?? VORSCHLAG.taeglichUm,
      ruheVon: ruheVon ?? VORSCHLAG.ruheVon,
      ruheBis: ruheBis ?? VORSCHLAG.ruheBis,
      nachlaufMinuten: nachlaufMinuten ?? VORSCHLAG.nachlaufMinuten,
    };
  });
  protected readonly aufgaben = linkedSignal(
    () => (this.angaben() ?? VORSCHLAG).abDokumenten !== undefined,
  );
  protected readonly ruhezeit = linkedSignal(
    () => (this.angaben()?.abDokumenten ? this.angaben()! : VORSCHLAG).ruheVon !== undefined,
  );

  constructor() {
    let lief = false;
    effect((aufraeumen) => {
      if (!this.stand.hasValue() || this.stand.isLoading()) {
        return;
      }
      if (this.laeuft()) {
        const warten = setTimeout(() => this.stand.reload(), NACHSEHEN);
        aufraeumen(() => clearTimeout(warten));
      } else if (lief) {
        this.geaendert.emit();
      }
      lief = this.laeuft();
    });
  }

  /** Mit dem LLM kann sich ändern, ob es etwas zu wecken gibt. */
  aktualisiere() {
    this.stand.reload();
  }

  protected oeffne() {
    this.meldung.set(undefined);
    this.entfernen.set(false);
    this.offen.update((offen) => !offen);
  }

  protected readonly speichere = async (werte: Record<string, string>) => {
    const aufgaben = this.aufgaben();
    const ruhezeit = aufgaben && this.ruhezeit(); // Ohne wartende Aufgaben gibt es nichts, was ruhen könnte.
    await this.aenderung.sende('put', '/api/llm/wecken', {
      inhalt: {
        mac: werte['mac'],
        hoechstensMinuten: Number(werte['hoechstensMinuten']),
        abDokumenten: aufgaben ? Number(werte['abDokumenten']) : undefined,
        taeglichUm: aufgaben ? werte['taeglichUm'] : undefined,
        ruheVon: ruhezeit ? werte['ruheVon'] : undefined,
        ruheBis: ruhezeit ? werte['ruheBis'] : undefined,
        nachlaufMinuten: Number(werte['nachlaufMinuten']),
      },
    });
    this.fertig(angabe('llmPc.gespeichert'));
  };

  protected async teste() {
    this.meldung.set(undefined);
    try {
      await this.aenderung.sende('post', '/api/llm/wecken/test', {});
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
    this.stand.reload();
  }

  /** Holt erst das Programm: Mit dem neuen Schlüssel gilt der alte nicht mehr. */
  protected async lade(system: System) {
    this.meldung.set(undefined);
    const { datei, vorspann } = PROGRAMME[system];
    try {
      const vorlage = await firstValueFrom(
        this.http.get(`/llm-pc/${datei}`, { responseType: 'text' }),
      );
      const { schluessel } = await this.aenderung.sende('post', '/api/llm/wecken/programm', {});
      const inhalt = vorlage
        .replace('{{ADRESSE}}', this.adresse)
        .replace('{{SCHLUESSEL}}', schluessel);
      const adresse = URL.createObjectURL(new Blob([vorspann + inhalt]));
      const verweis = document.createElement('a');
      verweis.href = adresse;
      verweis.download = datei;
      verweis.click();
      setTimeout(() => URL.revokeObjectURL(adresse), 60_000);
      this.geladen.set(system);
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
    this.stand.reload();
  }

  protected zeitpunkt(zeit: string) {
    return this.texte.zeitpunkt(zeit);
  }

  protected async entferne() {
    try {
      await this.aenderung.sende('delete', '/api/llm/wecken', {});
      this.fertig(angabe('llmPc.entfernt'));
    } catch (fehler) {
      this.meldung.set(fehlertext(fehler));
    }
  }

  protected versuchAm({ anlass, beginn }: Versuch) {
    return this.t('llmPc.versuchAm', { anlass, zeitpunkt: this.texte.zeitpunkt(beginn) });
  }

  /** Was bisher geschah, der Reihe nach. */
  protected schritte({ beginn, ergebnis, schonWach, wachAm, endeAm }: Versuch): Angabe[] {
    const nach = (zeit: string) => ({
      sekunden: Math.round((Date.parse(zeit) - Date.parse(beginn)) / 1000),
    });
    const laeuft = ergebnis === 'LAEUFT';
    const schritte: Angabe[] = [];
    if (schonWach) {
      schritte.push(angabe('llmPc.schritt.schonWach'));
    } else if (ergebnis !== 'OHNE_WECKER' && ergebnis !== 'OHNE_NETZ') {
      schritte.push(angabe('llmPc.schritt.signal'));
      if (wachAm) {
        schritte.push(angabe('llmPc.schritt.wach', nach(wachAm)));
      } else if (laeuft) {
        schritte.push(angabe('llmPc.schritt.wartetAufPc'));
      }
    }
    if (ergebnis === 'BEREIT' && endeAm) {
      schritte.push(angabe('llmPc.schritt.bereit', nach(endeAm)));
    } else if (laeuft && wachAm) {
      schritte.push(angabe('llmPc.schritt.wartetAufLlm'));
    }
    return schritte;
  }

  protected folgerung({ ergebnis, schonWach }: Versuch): Angabe | undefined {
    switch (ergebnis) {
      case 'BEREIT':
        return schonWach ? angabe('llmPc.ergebnis.schonWach') : undefined;
      case 'KEINE_ANTWORT':
        return angabe('llmPc.ergebnis.keineAntwort');
      case 'OHNE_LLM':
        return angabe('llmPc.ergebnis.ohneLlm');
      case 'OHNE_NETZ':
        return angabe('llmPc.ergebnis.ohneNetz');
      case 'OHNE_WECKER':
        return angabe('llmPc.ohneWecker');
      default:
        return undefined;
    }
  }

  private fertig(meldung: Angabe) {
    this.offen.set(false);
    this.entfernen.set(false);
    this.geladen.set(undefined);
    this.meldung.set(meldung);
    this.stand.reload();
    this.geaendert.emit();
  }
}
