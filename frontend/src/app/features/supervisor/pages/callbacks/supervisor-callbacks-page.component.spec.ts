import { of } from 'rxjs';
import { describeCallbackStatusPage } from '../../../agent/pages/callbacks/callback-status-page.spec-helper';
import { UserService } from '../../services/user.service';
import { SupervisorCallbacksPageComponent } from './supervisor-callbacks-page.component';

describeCallbackStatusPage('SupervisorCallbacksPageComponent', SupervisorCallbacksPageComponent, [
  { provide: UserService, useValue: { getUsers: () => of({ content: [], totalElements: 0 }) } },
]);
