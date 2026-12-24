import { provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  ApplicationConfig,
  inject,
  isDevMode,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { TitleStrategy, provideRouter, withInMemoryScrolling } from '@angular/router';
import { provideServiceWorker } from '@angular/service-worker';
import { sitzungBeobachten } from './anmeldung/anmeldung';
import { routes } from './app.routes';
import { heimnetzBeobachten } from './rahmen/heimnetz';
import { Seitentitel } from './rahmen/seitentitel';
import { Texte } from './sprache/texte';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    // Bis das Konto feststeht, gilt die Sprache des Browsers.
    provideAppInitializer(() => inject(Texte).wechsle()),
    provideHttpClient(withInterceptors([heimnetzBeobachten, sitzungBeobachten])),
    provideRouter(
      routes,
      withInMemoryScrolling({ scrollPositionRestoration: 'enabled', anchorScrolling: 'enabled' }),
    ),
    provideServiceWorker('ngsw-worker.js', { enabled: !isDevMode() }),
    { provide: TitleStrategy, useClass: Seitentitel },
  ],
};
