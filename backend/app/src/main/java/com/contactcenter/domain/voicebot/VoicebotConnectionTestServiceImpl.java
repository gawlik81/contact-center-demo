package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult.ErrorCode;
import com.contactcenter.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Not transactional on purpose: the configuration comes from the provider's own short transaction and no database
 * connection is held while ElevenLabs is asked.
 *
 * <p><strong>Region.</strong> The region of the form (when sent) is the one tested. The API key is bound to the region
 * of its account, so the STORED key is never sent to another region: a different region without a typed key ends as
 * {@code NOT_CONFIGURED} with {@code missing=["apiKey"]} and no outbound request.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class VoicebotConnectionTestServiceImpl implements VoicebotConnectionTestService {

    private final VoicebotConfigProvider configProvider;
    private final VoicebotConnectionProbe probe;
    private final VoicebotConnectionTestRateLimiter rateLimiter;

    private record Form(String apiKey, String agentId, VoicebotRegion region) {}

    @Override
    public VoicebotConnectionTestResult test(UUID tenantId, VoicebotConnectionTestRequest request) {
        if (tenantId == null || !tenantId.equals(TenantContext.getTenantId())) {
            throw new AccessDeniedException("Tenant mismatch");
        }
        Form form = validate(request);

        Optional<VoicebotRuntimeConfig> stored = configProvider.find(tenantId);
        VoicebotRegion storedRegion = stored.map(VoicebotRuntimeConfig::region).orElse(VoicebotRegion.US);
        VoicebotRegion region = form.region() != null ? form.region() : storedRegion;

        String agentId = form.agentId() != null ? form.agentId()
                : stored.map(VoicebotRuntimeConfig::agentId).filter(id -> !id.isBlank()).orElse(null);
        String apiKey = form.apiKey() != null ? form.apiKey()
                : stored.filter(c -> c.region() == region).map(VoicebotRuntimeConfig::apiKey)
                        .filter(key -> !key.isBlank()).orElse(null);

        List<String> missing = new ArrayList<>(2);
        if (agentId == null) {
            missing.add("agentId");
        }
        if (apiKey == null) {
            missing.add("apiKey");
        }
        if (!missing.isEmpty()) {
            boolean otherRegion = apiKey == null
                    && stored.filter(c -> c.region() != region && c.apiKey() != null).isPresent();
            return VoicebotConnectionTestResult.notConfigured(missing, otherRegion);
        }
        if (!VoicebotAgentIds.isValid(agentId)) {
            // only a stored id can get here (a typed one is rejected above); no such agent can exist
            return VoicebotConnectionTestResult.failed(ErrorCode.AGENT_NOT_FOUND);
        }

        OptionalLong retryAfter = rateLimiter.tryAcquire(tenantId);
        if (retryAfter.isPresent()) {
            throw new VoicebotConnectionTestRateLimitedException(retryAfter.getAsLong());
        }

        VoicebotConnectionProbe.Result result = probe.probe(region, apiKey, agentId);
        log.info("[VoicebotConnectionTest] tenant={}, region={}, formKey={}, formAgent={}, outcome={}",
                tenantId, region, form.apiKey() != null, form.agentId() != null, result.outcome());
        if (result.outcome() != VoicebotConnectionProbe.Outcome.OK) {
            return VoicebotConnectionTestResult.failed(ErrorCode.valueOf(result.outcome().name()));
        }
        Integer tenantLimit = stored.map(VoicebotRuntimeConfig::maxConcurrentCalls).orElse(null);
        return VoicebotConnectionTestResult.ok(warnings(result.agent(), tenantLimit));
    }

    private static List<String> warnings(VoicebotConnectionProbe.AgentSettings agent, Integer tenantLimit) {
        List<String> warnings = new ArrayList<>();
        if (agent.burstingEnabled()) {
            warnings.add("BURST_ENABLED");
        }
        if (agent.queueingEnabled()) {
            warnings.add("QUEUEING_ENABLED");
        }
        if (agent.agentConcurrencyLimit() != null && tenantLimit != null
                && agent.agentConcurrencyLimit() < tenantLimit) {
            warnings.add("AGENT_LIMIT_BELOW_OURS");
        }
        if (!agent.postCallWebhook()) {
            warnings.add("NO_POST_CALL_WEBHOOK");
        } else if (!agent.transcriptEvent()) {
            warnings.add("TRANSCRIPT_EVENT_MISSING");
        }
        return warnings;
    }

    private static Form validate(VoicebotConnectionTestRequest request) {
        if (request == null) {
            return new Form(null, null, null);
        }
        Map<String, String> errors = new LinkedHashMap<>();

        VoicebotRegion region = null;
        if (request.region() != null && !request.region().isBlank()) {
            try {
                region = VoicebotRegion.valueOf(request.region().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                errors.put("region", "Dozwolone wartości: US, EU, IN, SG");
            }
        }

        String agentId = null;
        if (request.agentId() != null && !request.agentId().isBlank()) {
            agentId = request.agentId().trim();
            if (!VoicebotAgentIds.isValid(agentId)) {
                errors.put("agentId", VoicebotConfigServiceImpl.AGENT_ID_ERROR);
            }
        }

        String apiKey = null;
        if (request.apiKey() != null && !request.apiKey().isEmpty()) {
            apiKey = request.apiKey().trim();
            if (apiKey.length() > VoicebotConfigServiceImpl.MAX_API_KEY_LENGTH
                    || !VoicebotConfigServiceImpl.HEADER_SAFE.matcher(apiKey).matches()) {
                errors.put("apiKey", "Klucz API zawiera niedozwolone znaki lub jest zbyt długi");
            }
        }

        if (!errors.isEmpty()) {
            throw new VoicebotConfigValidationException(errors);
        }
        return new Form(apiKey, agentId, region);
    }
}
