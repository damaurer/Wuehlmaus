const FORMAT = new Intl.DateTimeFormat('de-DE', { dateStyle: 'long', timeStyle: 'short' });

/** Zeitangabe des Backends in der Uhrzeit dieses Geräts. */
export function zeitpunkt(angabe: string) {
  return FORMAT.format(new Date(angabe));
}
