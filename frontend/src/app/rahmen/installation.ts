import { DOCUMENT, Injectable, computed, inject, signal } from '@angular/core';

/** Chrome und Edge bieten die Installation über dieses Ereignis an, in TypeScript fehlt der Typ. */
interface Installationsangebot extends Event {
  prompt(): Promise<unknown>;
}

/** Ob und wie sich die Wühlmaus auf diesem Gerät als App installieren lässt. */
@Injectable({ providedIn: 'root' })
export class Installation {
  private readonly fenster = inject(DOCUMENT).defaultView;
  private readonly angebot = signal<Installationsangebot | undefined>(undefined);
  private readonly installiert = signal(
    this.fenster?.matchMedia?.('(display-mode: standalone)').matches ?? false,
  );

  readonly stand = computed(() => {
    if (this.installiert()) {
      return 'installiert';
    }
    if (this.angebot()) {
      return 'angeboten';
    }
    return this.fenster?.isSecureContext ? 'ueber-browsermenue' : 'https-fehlt';
  });

  /** Muss beim Start laufen, das Angebot des Browsers kommt nur einmal. */
  beobachte() {
    this.fenster?.addEventListener('beforeinstallprompt', (ereignis) => {
      ereignis.preventDefault();
      this.angebot.set(ereignis as Installationsangebot);
    });
    this.fenster?.addEventListener('appinstalled', () => this.installiert.set(true));
  }

  async installiere() {
    const angebot = this.angebot();
    // Der Browser erlaubt jedes Angebot nur einmal.
    this.angebot.set(undefined);
    await angebot?.prompt();
  }
}
