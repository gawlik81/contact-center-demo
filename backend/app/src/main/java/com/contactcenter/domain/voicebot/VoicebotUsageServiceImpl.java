package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotUsageResponse;
import com.contactcenter.security.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Not transactional on purpose: the configuration comes from the provider's own short transaction and no database
 * connection is held while Redis or ElevenLabs are asked.
 */
@Service
@RequiredArgsConstructor
class VoicebotUsageServiceImpl implements VoicebotUsageService {

    private final VoicebotConfigProvider configProvider;
    private final VoicebotSlotService slots;
    private final VoicebotPlatformProperties platform;
    private final VoicebotProviderUsage providerUsage;

    @Override
    public VoicebotUsageResponse get(UUID tenantId) {
        if (tenantId == null || !tenantId.equals(TenantContext.getTenantId())) {
            throw new AccessDeniedException("Tenant mismatch");
        }
        Optional<VoicebotRuntimeConfig> config = configProvider.find(tenantId);
        Integer limit = config.map(VoicebotRuntimeConfig::maxConcurrentCalls).orElse(null);
        Integer ceiling = platform.getGlobalMaxConcurrentCalls();

        Counters counters = readCounters(tenantId, ceiling);
        Long providerLive = config.filter(c -> mayAskProvider(tenantId, c))
                .map(c -> boxed(providerUsage.liveCalls(c)))
                .orElse(null);

        return new VoicebotUsageResponse(
                counters != null,
                platform.isEnabled(),
                config.isPresent(),
                config.map(VoicebotRuntimeConfig::enabled).orElse(false),
                counters == null ? null : counters.active(),
                limit,
                effectiveLimit(limit, ceiling),
                counters == null ? null : counters.ceilingReached(),
                counters == null ? null : counters.skipped().today(),
                counters == null ? null : counters.skipped().last7Days(),
                providerLive);
    }

    private record Counters(long active, boolean ceilingReached, VoicebotSlotService.SkippedCalls skipped) {}

    /** All counters or none: a partly readable Redis is reported as unavailable (null). */
    private Counters readCounters(UUID tenantId, Integer ceiling) {
        OptionalLong active = slots.activeCount(tenantId);
        if (active.isEmpty()) {
            return null;
        }
        boolean ceilingReached = false;
        if (ceiling != null) {
            OptionalLong global = slots.activeCountGlobal();
            if (global.isEmpty()) {
                return null;
            }
            ceilingReached = global.getAsLong() >= ceiling;
        }
        Optional<VoicebotSlotService.SkippedCalls> skipped = slots.skippedCalls(tenantId);
        if (skipped.isEmpty()) {
            return null;
        }
        return new Counters(active.getAsLong(), ceilingReached, skipped.get());
    }

    /** No outbound request for a bot that is switched off (by the platform or the tenant) or not set up. */
    private boolean mayAskProvider(UUID tenantId, VoicebotRuntimeConfig config) {
        return platform.isEnabled() && config.enabled() && config.isComplete()
                && configProvider.isAiAgentsAllowed(tenantId);
    }

    private static Long boxed(OptionalLong value) {
        return value.isPresent() ? value.getAsLong() : null;
    }

    /** Same rule as the configuration view: min(tenant limit, platform ceiling), null when neither exists. */
    private static Integer effectiveLimit(Integer tenantLimit, Integer ceiling) {
        if (tenantLimit == null) {
            return ceiling;
        }
        return ceiling == null ? tenantLimit : Math.min(tenantLimit, ceiling);
    }
}
