package com.contactcenter.domain.tenant;

import com.twilio.http.TwilioRestClient;

import java.time.Instant;
import java.util.Optional;

/**
 * Twilio Credentials API for the FCM Push Credential (BE-351; spike BE-348: {@code Type=fcm}, {@code Secret} = the whole
 * service-account JSON). Behind an interface so the provisioning logic is tested without the network.
 *
 * <p>Implementations must never put the secret into an exception message or a log line.
 */
interface PushCredentialGateway {

    /** A credential as Twilio reports it (never contains the secret: Twilio does not return it). */
    record RemoteCredential(String sid, Instant updatedAt) {
    }

    /** Finds the FCM credential with this friendly name in the account of {@code client}. */
    Optional<RemoteCredential> findFcm(TwilioRestClient client, String friendlyName);

    /** Creates an FCM credential; returns its SID. */
    RemoteCredential createFcm(TwilioRestClient client, String friendlyName, String secret);

    /** Updates the secret of an existing FCM credential in place (the SID stays; deleting would drop registrations). */
    RemoteCredential updateFcm(TwilioRestClient client, String sid, String friendlyName, String secret);
}
