import type { Frist } from './fristenliste';

/**
 * Öffnet einen neuen Eintrag im Google Kalender, am Handy in dessen App. Die nimmt Kalenderdateien oft nicht an. Google
 * erfährt nur, was im Eintrag stehen muss, also keinen Betrag, keinen Absender und keine Adresse der Wühlmaus.
 */
export function googleKalender(
  { art, tag: ende, uhrzeit, rechenweg, dokument }: Frist,
  was: string,
) {
  const tag = rechenweg?.kalendertag ?? ende;
  const danach = new Date(`${tag}T00:00:00Z`);
  danach.setUTCDate(danach.getUTCDate() + 1);
  let tage = [tag, danach.toISOString().slice(0, 10)].map((t) => t.replaceAll('-', ''));
  if (art === 'TERMIN' && uhrzeit) {
    // Ohne Zeitzone gilt die des Kalenders. Wie lange ein Termin dauert, steht selten dabei.
    const beginn = new Date(`${tag}T${uhrzeit}:00Z`);
    tage = [beginn, new Date(beginn.getTime() + 3_600_000)].map((zeit) =>
      zeit.toISOString().slice(0, 19).replace(/[-:]/g, ''),
    );
  }
  const angaben = new URLSearchParams({
    action: 'TEMPLATE',
    text: `${was}: ${dokument.titel}`,
    dates: tage.join('/'),
  });
  return `https://calendar.google.com/calendar/render?${angaben}`;
}
