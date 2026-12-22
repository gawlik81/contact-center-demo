import {
  APP_INITIALIZER,
  ApplicationConfig,
  ErrorHandler,
  provideAppInitializer,
  inject,
  Injector,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import {
  provideRouter,
  withComponentInputBinding,
  withNavigationErrorHandler,
  withRouterConfig,
} from '@angular/router';
import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { provideTransloco } from '@jsverse/transloco';

import { routes } from './app.routes';
import { authInterceptor } from './core/interceptors/auth.interceptor';
import { errorHandlerInterceptor } from './core/interceptors/error-handler.interceptor';
import { chunkLoadNavigationErrorHandler } from './core/chunk-load-navigation-error-handler';
import { RELOAD_BLOCKERS } from './core/services/app-update.service';
import { AppErrorHandler } from './core/app-error-handler';
import { TranslocoHttpLoader } from './core/transloco-http-loader';
import { SoftphoneService } from './features/agent/services/softphone.service';
import { ThemeService } from './core/services/theme.service';
import { LanguageService } from './core/services/language.service';
import { environment } from '../environments/environment';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(
      routes,
      withComponentInputBinding(),
      withRouterConfig({ paramsInheritanceStrategy: 'always' }),
      withNavigationErrorHandler(chunkLoadNavigationErrorHandler),
    ),
    provideHttpClient(withFetch(), withInterceptors([authInterceptor, errorHandlerInterceptor])),
    { provide: ErrorHandler, useClass: AppErrorHandler },
    {
      // Never auto-reload over a live voice call (ringing, active or on hold).
      provide: RELOAD_BLOCKERS,
      useFactory: () => {
        const injector = inject(Injector);
        return [() => injector.get(SoftphoneService).callOrLegActive()];
      },
    },
    provideTransloco({
      config: {
        availableLangs: ['pl', 'en', 'de', 'uk'],
        defaultLang: 'pl',
        fallbackLang: 'en',
        reRenderOnLangChange: true,
        prodMode: environment.production,
      },
      loader: TranslocoHttpLoader,
    }),
    // Apply the stored theme on every route, including /auth/* where no navbar injects it.
    provideAppInitializer(() => {
      inject(ThemeService);
    }),
    {
      provide: APP_INITIALIZER,
      useFactory: (languageService: LanguageService) => () => languageService.init(),
      deps: [LanguageService],
      multi: true,
    },
  ],
};
