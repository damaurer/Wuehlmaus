import type { Texte } from '../sprache/texte';
import type { Feld } from './formular-feld';

export function feldname(feld: Feld, t: Texte['t']) {
  return (
    feld.beschriftung ||
    (feld.eigenes
      ? t(feld.art === 'UNTERSCHRIFT' ? 'formular.unterschrift' : 'formular.eigenes')
      : t('formular.feld', { nr: feld.nr }))
  );
}
