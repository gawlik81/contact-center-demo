package com.contactcenter.domain.tenant;

import com.twilio.http.TwilioRestClient;
import com.twilio.rest.chat.v2.Credential;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** SDK implementation of {@link PushCredentialGateway} (Twilio Chat v2 Credentials, which also serve Voice push). */
@Slf4j
@Component
class TwilioPushCredentialGateway implements PushCredentialGateway {

    private static final long PAGE_SIZE = 1000L;

    /**
     * Finds the FCM credential by friendly name. Twilio does not enforce unique names, so duplicates are possible (an
     * older race, or a hand-made one): the choice is made deterministic - the OLDEST (then by SID) wins every time -
     * and a warning with the count (no names of secrets exist here) tells the operator to clean the account up.
     */
    @Override
    public Optional<RemoteCredential> findFcm(TwilioRestClient client, String friendlyName) {
        List<Credential> matches = new ArrayList<>();
        for (Credential credential : Credential.reader().setPageSize(PAGE_SIZE).read(client)) {
            if (credential.getType() == Credential.PushService.FCM
                    && friendlyName.equals(credential.getFriendlyName())) {
                matches.add(credential);
            }
        }
        if (matches.size() > 1) {
            log.warn("[PushCredential] Wiele poswiadczen FCM o tej samej nazwie w koncie Twilio: count={} - uzyto "
                    + "najstarszego, pozostale do recznego usuniecia", matches.size());
        }
        return matches.stream()
                .min(Comparator.comparing((Credential c) -> c.getDateCreated(),
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Credential::getSid, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(TwilioPushCredentialGateway::toRemote);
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
