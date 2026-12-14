package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;

import java.util.UUID;

/**
 * Administration of the tenant's own voicebot configuration (BE-321) for the REST layer: every method returns a view
 * WITHOUT secrets. The decrypted values are only available to the runtime through {@link VoicebotConfigProvider}.
 *
 * <p>The tool-secret generation/rotation and the webhook secret belong to BE-322; this service never writes them.
 */
public interface VoicebotConfigService {

    /** Header that carries the tool secret in the ElevenLabs agent tool (route of BE-325). */
    String TOOL_SECRET_HEADER = "X-CC-Tool-Secret";

    /** Path (below the application base URL) of the {@code escalate} tool of the tenant (BE-325). */
    String TOOL_ESCALATE_PATH = "/api/webhooks/elevenlabs/tools/%s/escalate";

    /** Path (below the application base URL) of the {@code save_data} tool of the tenant (BE-338). */
    String TOOL_SAVE_DATA_PATH = "/api/webhooks/elevenlabs/tools/%s/save-data";

    /** Path (below the application base URL) of the post-call webhook of the tenant (BE-326). */
    String POST_CALL_PATH = "/api/webhooks/elevenlabs/post-call/%s";

    /** The configuration of the tenant, or the empty state ({@code configured=false}) when none is saved. */
    VoicebotConfigResponse get(UUID tenantId);

    /**
     * Creates or updates the configuration. Non-secret fields are replaced as sent; the limit must be explicit
     * ({@code maxConcurrentCalls} 0..1000 XOR {@code unlimited=true}); the API key is replaced only when a non-empty
     * value is sent. A request that changes nothing is a no-op: no write, no audit entry, no cache invalidation.
     *
     * @throws VoicebotConfigValidationException invalid input (400)
     * @throws VoicebotConfigConflictException   stale version, missing permission or incomplete configuration (409)
     */
    VoicebotConfigResponse save(UUID tenantId, VoicebotConfigRequest request);

    /**
     * Hard-deletes the row with its secrets (OD-16). Requires the version the client saw: a stale one is a 409
     * ({@code VERSION_CONFLICT}). Idempotent only when there is no configuration at all.
     *
     * @return true when a row was removed
     * @throws VoicebotConfigValidationException the version is missing
     * @throws VoicebotConfigConflictException   the version is stale
     */
    boolean delete(UUID tenantId, Long version);
}
