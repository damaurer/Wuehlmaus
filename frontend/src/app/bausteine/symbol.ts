import { Component, computed, input } from '@angular/core';

const LINIEN = {
  assistent: 'M4 5h16v11H11l-4 4v-4H4z',
  dokumente: 'M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6',
  notiz: 'M5 4h14v11l-5 5H5zM19 15h-5v5M8.5 8.5h7M8.5 12h4',
  erfassen: 'M4 8h4l2-3h4l2 3h4v11H4zM8.5 13a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0',
  eingang: 'M4 13l3-8h10l3 8v6H4zM4 13h5l1 3h4l1-3h5',
  ueberblick: 'M4 5h16v15H4zM4 10h16M8 3v4M16 3v4M8 14h3M14 14h2',
  ablageorte:
    'M12 21s7-6.2 7-11.5A7 7 0 0 0 5 9.5C5 14.8 12 21 12 21zM9.6 9.5a2.4 2.4 0 1 0 4.8 0a2.4 2.4 0 1 0-4.8 0',
  quellen: 'M12 3v10M8 9l4 4 4-4M4 15v5h16v-5',
  hochladen: 'M12 13V3M8 7l4-4 4 4M4 15v5h16v-5',
  einstellungen:
    'M4 7h9M17 7h3M4 17h3M11 17h9M13 7a2 2 0 1 0 4 0a2 2 0 1 0-4 0M7 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0',
  zurueck: 'M14.5 5.5L8 12l6.5 6.5',
  weiter: 'M9.5 5.5L16 12l-6.5 6.5',
  links: 'M19 12H5M11 6l-6 6 6 6',
  rechts: 'M5 12h14M13 6l6 6-6 6',
  hoch: 'M12 19V5M6 11l6-6 6 6',
  runter: 'M12 5v14M6 13l6 6 6-6',
  groesser: 'M12 5v14M5 12h14',
  kleiner: 'M5 12h14',
  haken: 'M5 12.5l4.5 4.5L19 7.5',
  schliessen: 'M6 6l12 12M18 6L6 18',
  menue: 'M4 7h16M4 12h16M4 17h16',
  warnung: 'M12 4l9 16H3zM12 10v4M12 17v.5',
} as const;

export type SymbolName = keyof typeof LINIEN;

/** Liniensymbol in der Farbe des Textes. Es ist nur Zierde, der Name steht daneben oder als `aria-label` am Knopf. */
@Component({
  selector: 'app-symbol',
  template: `
    <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true" [class.pfeil]="pfeil()">
      <path [attr.d]="linien[name()]" />
    </svg>
  `,
  styles: `
    :host {
      display: inline-flex;
      flex: none;
    }
    /* Pfeile zeigen in Leserichtung. */
    :host-context([dir='rtl']) .pfeil {
      transform: scaleX(-1);
    }
    path {
      fill: none;
      stroke: currentColor;
      stroke-width: 1.8;
      stroke-linecap: round;
      stroke-linejoin: round;
    }
  `,
})
export class Symbolbild {
  readonly name = input.required<SymbolName>();
  protected readonly linien = LINIEN;
  protected readonly pfeil = computed(() => ['zurueck', 'weiter'].includes(this.name()));
}
