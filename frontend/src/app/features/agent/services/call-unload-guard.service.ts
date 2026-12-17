import { DOCUMENT } from '@angular/common';
import { Injectable, effect, inject } from '@angular/core';
import { SoftphoneService } from './softphone.service';

/**
 * Asks the browser to confirm a reload / tab close while a call is ringing or connected.
 *
 * The call runs in this tab (Twilio Voice over WebRTC), so leaving the page drops the customer.
 * `SoftphoneService.callOrLegActive` is true for every session state except ENDED (incoming,
 * outbound, held, transferring, consultation) and also while a Twilio leg exists without a
 * session yet (outbound dialling). Warning on an offered but not yet accepted RINGING call is
 * deliberate: the customer is already waiting on this tab, and a reload drops them.
 * The listener exists only while that is true; the effect cleanup removes it when the call ends,
 * and also when the owning component (the agent shell) is destroyed, i.e. on logout.
 * Browsers ignore custom prompt text.
 *
 * Provide at component level (AgentShellComponent), not in root.
 */
@Injectable()
export class CallUnloadGuardService {
  private readonly softphone = inject(SoftphoneService);
  private readonly win = inject(DOCUMENT).defaultView;

  constructor() {
    effect((onCleanup) => {
      if (!this.win || !this.softphone.callOrLegActive()) return;
      const win = this.win;
      const handler = (event: BeforeUnloadEvent): void => {
        event.preventDefault();
        // Legacy requirement of some browsers for the native prompt.
        event.returnValue = '';
      };
      win.addEventListener('beforeunload', handler);
      onCleanup(() => win.removeEventListener('beforeunload', handler));
    });
  }
}
