package com.contactcenter.infrastructure.websocket;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Wire format on the Redis fan-out channel (JSON, UTF-8).
 *
 * @param v        format version; the receiver drops versions it does not understand (rolling deploys)
 * @param src      id of the publishing instance - the receiver ignores its own envelopes (already delivered locally)
 * @param dest     STOMP destination, one of the allow-listed shapes ({@code StompDestinations})
 * @param tenantId tenant of the event; for tenant topics it MUST equal the tenant embedded in {@code dest}
 * @param ts       publish time, epoch millis (lag metric; subject to clock skew between hosts)
 * @param payload  the event already serialized by the messaging converter (JSON text), delivered byte-for-byte
 * @param sig      HMAC-SHA256 signature (BE-242, base64url) over the channel name and every field above; absent when
 *                 signing is off. See {@link WebSocketChannelSigner}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WebSocketFanoutEnvelope(int v, String src, String dest, UUID tenantId, long ts, String payload,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) String sig) {

    public static final int VERSION = 1;

    // Plain mapper: the envelope holds only strings, a UUID and numbers (the event itself is already serialized).
    private static final ObjectMapper MAPPER = JsonMappers.legacyBuilder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** An unsigned envelope. */
    public WebSocketFanoutEnvelope(int v, String src, String dest, UUID tenantId, long ts, String payload) {
        this(v, src, dest, tenantId, ts, payload, null);
    }

    /**
     * Fixed-order, NUL-separated form of the fields covered by the signature ({@code payload} last: it is the only
     * free-form text and a NUL cannot occur unescaped in JSON, so the fields cannot be shifted into one another).
     */
    @JsonIgnore
    public String canonicalForSigning() {
        return v + "\0" + nullToEmpty(src) + "\0" + nullToEmpty(dest) + "\0" + (tenantId == null ? "" : tenantId)
                + "\0" + ts + "\0" + nullToEmpty(payload);
    }

    /** Copy of this envelope carrying {@code signature}. */
    public WebSocketFanoutEnvelope withSignature(String signature) {
        return new WebSocketFanoutEnvelope(v, src, dest, tenantId, ts, payload, signature);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    public String toJson() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialize WebSocket fan-out envelope", e);
        }
    }

    /** @throws JacksonException (unchecked) on malformed JSON (the receiver counts it as a drop) */
    public static WebSocketFanoutEnvelope fromJson(byte[] json) throws JacksonException {
        return MAPPER.readValue(json, WebSocketFanoutEnvelope.class);
    }
}
