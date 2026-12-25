import type { Frist } from './fristenliste';

/**
 * Öffnet einen neuen Eintrag im Google Kalender, am Handy in dessen App. Die nimmt Kalenderdateien oft nicht an. Google
 * erfährt nur, was im Eintrag stehen muss, also keinen Betrag, keinen Absender und keine Adresse der Wühlmaus.
 */
export function googleKalender({ tag: ende, rechenweg, dokument }: Frist, was: string) {
  const tag = rechenweg?.kalendertag ?? ende;
  const danach = new Date(`${tag}T00:00:00Z`);
  danach.setUTCDate(danach.getUTCDate() + 1);
  const tage = [tag, danach.toISOString().slice(0, 10)].map((t) => t.replaceAll('-', ''));
  const angaben = new URLSearchParams({
    action: 'TEMPLATE',
    text: `${was}: ${dokument.titel}`,
    dates: tage.join('/'),
  });
  return `https://calendar.google.com/calendar/render?${angaben}`;
}
