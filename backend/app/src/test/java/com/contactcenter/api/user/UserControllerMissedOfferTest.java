package com.contactcenter.api.user;

import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@DisplayName("PATCH /users/me/status po straconej ofercie polaczenia (BE-433)")
class UserControllerMissedOfferTest {

    private final UUID tenant = UUID.randomUUID();
    private final UUID agent = UUID.randomUUID();
    private final UserService users = mock(UserService.class);
    private final AgentAnswerClaims claims =
            new AgentAnswerClaims(RedisTestContainer.stringTemplate(), mock(WebSocketEventBroadcaster.class));

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private void patch(AppUser.UserStatus status) {
        TenantContext.setTenantId(tenant);
        TenantContext.setUserId(agent);
        UserController controller = new UserController(users);
        controller.setAnswerClaims(claims);
        controller.updateOwnStatus(new UpdateStatusRequest(status));
    }

    @Test
    @DisplayName("spoznione BUSY jest odrzucane (OFFER_MISSED), inne statusy i nowa odebrana rozmowa przechodza")
    void lateBusyIsRefused() {
        claims.markOfferMissed(tenant, agent);

        assertThatThrownBy(() -> patch(AppUser.UserStatus.BUSY)).isInstanceOf(InvalidOperationException.class);
        verify(users, never()).updateStatus(agent, new UpdateStatusRequest(AppUser.UserStatus.BUSY), tenant);

        patch(AppUser.UserStatus.AVAILABLE);
        verify(users).updateStatus(agent, new UpdateStatusRequest(AppUser.UserStatus.AVAILABLE), tenant);

        claims.clearOfferMissed(tenant, agent);
        patch(AppUser.UserStatus.BUSY);
        verify(users).updateStatus(agent, new UpdateStatusRequest(AppUser.UserStatus.BUSY), tenant);
    }
}
