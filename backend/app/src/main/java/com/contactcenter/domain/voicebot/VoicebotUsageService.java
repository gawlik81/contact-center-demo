package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotUsageResponse;

import java.util.UUID;

/** Read-only usage of the tenant's own voicebot limit for the administrator (BE-329). */
public interface VoicebotUsageService {

    /**
     * Never fails because of Redis ({@code available=false}) or the provider ({@code providerLiveCount} absent).
     * Numbers of other tenants are never returned, only whether the platform ceiling is reached.
     *
     * @param tenantId must be the tenant of the request context
     */
    VoicebotUsageResponse get(UUID tenantId);
}
