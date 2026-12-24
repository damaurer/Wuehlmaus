import { angabe } from './texte';

/** Ein Text, wie ihn das Backend schickt, mit beliebigem Wortlaut. */
export const wortlaut = (text: string) => angabe('allgemein.wortlaut', { text });
