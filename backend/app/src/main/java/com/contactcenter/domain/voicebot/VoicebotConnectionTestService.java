package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult;

import java.util.UUID;

/** "Test connection" of the tenant's voicebot configuration (BE-330). Saves nothing. */
public interface VoicebotConnectionTestService {

    /**
     * @param request unsaved values of the form; null or empty fields fall back to the stored configuration
     * @return the outcome of the test (also when it failed)
     * @throws VoicebotConfigValidationException           a form value is malformed (400)
     * @throws VoicebotConnectionTestRateLimitedException   the tenant's own limit of tests is exhausted (429)
     */
    VoicebotConnectionTestResult test(UUID tenantId, VoicebotConnectionTestRequest request);
}
