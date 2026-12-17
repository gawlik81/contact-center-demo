import { TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Subject } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { TransferAgentItem } from '../../models/call-session.model';
import { SoftphoneService } from '../../services/softphone.service';
import { TransferAgentListComponent } from './transfer-agent-list.component';

describe('TransferAgentListComponent', () => {
  let requests: Subject<TransferAgentItem[]>[];
  const fetchTransferAgents = vi.fn(() => {
    const request = new Subject<TransferAgentItem[]>();
    requests.push(request);
    return request;
  });

  beforeEach(() => {
    requests = [];
    fetchTransferAgents.mockClear();
    TestBed.configureTestingModule({
      imports: [
        TransferAgentListComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: {} },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
          preloadLangs: true,
        }),
      ],
      providers: [{ provide: SoftphoneService, useValue: { fetchTransferAgents } }],
    });
  });

  const create = async () => {
    const fixture = TestBed.createComponent(TransferAgentListComponent);
    fixture.componentRef.setInput('transferMode', 'BLIND');
    await fixture.whenStable();
    return fixture;
  };

  it('loads the colleague snapshot over REST when the panel opens', async () => {
    const fixture = await create();
    requests[0].next([
      { agentId: 'a-2', firstName: 'Anna', lastName: 'Nowak', status: 'AVAILABLE', queueNames: [] },
    ]);
    await fixture.whenStable();

    expect(fetchTransferAgents).toHaveBeenCalledTimes(1);
    expect(fixture.nativeElement.textContent).toContain('Anna Nowak');
  });

  it('offers a retry after a failed load and shows the list once it succeeds', async () => {
    const fixture = await create();
    const el = fixture.nativeElement as HTMLElement;
    requests[0].error(new Error('boom'));
    await fixture.whenStable();

    el.querySelector<HTMLButtonElement>('.transfer-agent-list__retry')!.click();
    await fixture.whenStable();
    expect(el.querySelector('[role="alert"]')).toBeNull();
    expect(document.activeElement).toBe(el.querySelector('.transfer-agent-list__search'));
    expect(el.querySelector('[role="status"]')).not.toBeNull();

    requests[1].next([
      { agentId: 'a-2', firstName: 'Anna', lastName: 'Nowak', status: 'BREAK', queueNames: [] },
    ]);
    await fixture.whenStable();
    expect(el.textContent).toContain('Anna Nowak');
  });
});
