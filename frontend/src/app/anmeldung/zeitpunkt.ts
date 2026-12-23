const FORMAT = new Intl.DateTimeFormat('de-DE', { dateStyle: 'long', timeStyle: 'short' });

const TAG = new Intl.DateTimeFormat('de-DE', { dateStyle: 'long' });

/** Nur der Tag, an diesem Gerät. */
export function tag(angabe: string) {
  return TAG.format(new Date(angabe));
}

/** Zeitangabe des Backends in der Uhrzeit dieses Geräts. */
export function zeitpunkt(angabe: string) {
  return FORMAT.format(new Date(angabe));
}
