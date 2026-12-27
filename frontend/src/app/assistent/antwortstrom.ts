import type { components } from '../api/beschreibung';

export type Nachricht = components['schemas']['Nachricht'];

export type Karte = components['schemas']['Karte'];

/** Ob die Antwort darauf wartet, dass der LLM-PC hochfährt. Dann steht `beginn` da. */
export interface Weckstand {
  beginn?: string;
  bis?: string;
  /** Das Ersatzmodell könnte gleich antworten. */
  kurzMoeglich: boolean;
}

const NEUER_VERSUCH = 3_000;

interface Empfaenger {
  /** Die gefundenen Dokumente, noch vor dem ersten Text. */
  karten(karten: Karte[]): void;
  /** Der LLM-PC fährt hoch, oder das ist vorbei. */
  wecken(stand: Weckstand): void;
  /** Neuer Text. `ab` sagt, wie viele Zeichen der Antwort davor stehen. */
  text(neu: string, ab: number): void;
  /** Die fertige Nachricht. Danach kommt nichts mehr. */
  ende(nachricht: Nachricht): void;
  /** Der Server hat abgelehnt oder ist gerade aus. Es folgt ein neuer Versuch. */
  gestoert(): void;
}

/**
 * Sieht einer Antwort beim Entstehen zu, bis sie fertig ist oder die zurückgegebene Funktion es beendet.
 * Reißt die Verbindung ab, kommt nach dem Wiederverbinden alles noch einmal von Anfang an.
 */
export function verfolge(gespraech: string, nachricht: string, empfaenger: Empfaenger): () => void {
  let quelle: EventSource;
  let wiederholung: ReturnType<typeof setTimeout> | undefined;

  const verbinde = () => {
    // Der Service Worker würde den Strom sonst annehmen.
    quelle = new EventSource(`/api/gespraeche/${gespraech}/antworten/${nachricht}?ngsw-bypass`);
    quelle.addEventListener('karten', (ereignis) =>
      empfaenger.karten(JSON.parse(ereignis.data) as Karte[]),
    );
    quelle.addEventListener('wecken', (ereignis) =>
      empfaenger.wecken(JSON.parse(ereignis.data) as Weckstand),
    );
    quelle.addEventListener('text', (ereignis) => {
      const { ab, text } = JSON.parse(ereignis.data) as { ab: number; text: string };
      empfaenger.text(text, ab);
    });
    quelle.addEventListener('ende', (ereignis) => {
      quelle.close();
      empfaenger.ende(JSON.parse(ereignis.data) as Nachricht);
    });
    quelle.onerror = () => {
      // Sonst verbindet sich der Browser von selbst wieder.
      if (quelle.readyState === EventSource.CLOSED) {
        wiederholung = setTimeout(verbinde, NEUER_VERSUCH);
        empfaenger.gestoert();
      }
    };
  };
  verbinde();

  return () => {
    clearTimeout(wiederholung);
    quelle.close();
  };
}
