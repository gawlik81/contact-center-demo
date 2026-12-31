package com.contactcenter.domain.contact;

import com.contactcenter.domain.plugin.runtime.ExtensionPointPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("ContactServiceImpl.completeIvrContact (BE-312)")
class ContactServiceCompleteIvrTest {

    @Test
    @DisplayName("POST_CONTACT_END tylko gdy status faktycznie sie zmienil")
    void publishesPostContactEndOnlyOnChange() {
        ContactRepository repository = mock(ContactRepository.class);
        ExtensionPointPublisher publisher = mock(ExtensionPointPublisher.class);
        ContactServiceImpl service = new ContactServiceImpl(repository, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        service.setExtensionPointPublisher(publisher);
        UUID contactId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        Instant now = Instant.now();
        when(repository.completeIfInIvr(contactId, tenantId, now)).thenReturn(1, 0);

        assertThat(service.completeIvrContact(contactId, tenantId, now)).isTrue();
        assertThat(service.completeIvrContact(contactId, tenantId, now)).isFalse();

        verify(publisher, times(1)).publishPostContactEnd(eq(tenantId), any());
    }

    @Test
    @DisplayName("BE-341: rozlaczenie po 'next' - POST_CONTACT_END tylko gdy status faktycznie sie zmienil")
    void botHandledHangUpPublishesPostContactEndOnlyOnChange() {
        ContactRepository repository = mock(ContactRepository.class);
        ExtensionPointPublisher publisher = mock(ExtensionPointPublisher.class);
        ContactServiceImpl service = new ContactServiceImpl(repository, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        service.setExtensionPointPublisher(publisher);
        UUID contactId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        Instant now = Instant.now();
        when(repository.completeIfHandledByBot(contactId, tenantId, now)).thenReturn(1, 0);

        assertThat(service.completeIfHandledByBot(contactId, tenantId, now)).isTrue();
        assertThat(service.completeIfHandledByBot(contactId, tenantId, now)).isFalse();

        verify(publisher, times(1)).publishPostContactEnd(eq(tenantId), any());
    }
}
