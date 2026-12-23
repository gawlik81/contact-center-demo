package com.contactcenter.domain.tenant;

import com.twilio.http.TwilioRestClient;
import com.twilio.rest.chat.v2.Credential;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

/** SDK implementation of {@link PushCredentialGateway} (Twilio Chat v2 Credentials, which also serve Voice push). */
@Component
class TwilioPushCredentialGateway implements PushCredentialGateway {

    @Override
    public Optional<RemoteCredential> findFcm(TwilioRestClient client, String friendlyName) {
        for (Credential credential : Credential.reader().read(client)) {
            if (credential.getType() == Credential.PushService.FCM
                    && friendlyName.equals(credential.getFriendlyName())) {
                return Optional.of(toRemote(credential));
            }
        }
        return Optional.empty();
    }

    @Override
    public RemoteCredential createFcm(TwilioRestClient client, String friendlyName, String secret) {
        return toRemote(Credential.creator(Credential.PushService.FCM)
                .setFriendlyName(friendlyName)
                .setSecret(secret)
                .create(client));
    }

    @Override
    public RemoteCredential updateFcm(TwilioRestClient client, String sid, String friendlyName, String secret) {
        return toRemote(Credential.updater(sid)
                .setFriendlyName(friendlyName)
                .setSecret(secret)
                .update(client));
    }

    private static RemoteCredential toRemote(Credential credential) {
        Instant updated = credential.getDateUpdated() != null ? credential.getDateUpdated().toInstant() : null;
        return new RemoteCredential(credential.getSid(), updated);
    }
}
