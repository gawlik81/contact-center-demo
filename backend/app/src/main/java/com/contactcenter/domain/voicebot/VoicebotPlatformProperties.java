package com.contactcenter.domain.voicebot;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Platform-level (NOT per tenant) settings of the voicebot (EPIC-35, BE-323). No secrets and no tenant id here: the
 * API key, agent id and region of a tenant live in {@code tenant_voicebot_config} ({@link VoicebotRuntimeConfig}).
 *
 * <p>Single source of truth for: the allowed ElevenLabs base URL of every {@link VoicebotRegion} (a tenant picks a region
 * from the enum, never a URL - SSRF, OD-10), HTTP limits (BE-304), the slot TTL and global ceiling (BE-327; also read by
 * {@code VoicebotConfigServiceImpl} for {@code effectiveMaxConcurrentCalls}), the grace period of a rotated tool secret
 * and the kill switch.
 *
 * <p>Property prefix is {@code voicebot.platform}. The kill switch is {@code voicebot.platform.enabled}, NOT
 * {@code voicebot.enabled}: the latter already switches the separate Python ASR/NLU service (BE-014, default false)
 * and flipping its default would start that client everywhere.
 *
 * <p>Invalid platform values stop startup (an operator error visible at deploy time); an incomplete configuration of a
 * tenant never does.
 */
@Slf4j
@Getter
@Setter
@ConfigurationProperties(prefix = "voicebot.platform")
public class VoicebotPlatformProperties {

    /** Upper limits from BE-304: Twilio is waiting for the voice webhook while we call ElevenLabs. */
    public static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    public static final Duration MAX_READ_TIMEOUT = Duration.ofSeconds(4);
    public static final Duration MAX_TOOL_SECRET_GRACE = Duration.ofDays(7);
    static final Duration MIN_SLOT_TTL = Duration.ofMinutes(5);
    static final Duration RECOMMENDED_SLOT_TTL = Duration.ofMinutes(30);

    /** Literal hosts only - no DNS lookup. */
    private static final Pattern LOOPBACK_HOST =
            Pattern.compile("(?i)localhost|127(\\.\\d{1,3}){3}|\\[::1]");

    /** Kill switch: false = no tenant uses the bot (new calls take the queue/Whisper path), no database change. */
    private boolean enabled = true;

    /** Region -> API base URL; one entry per {@link VoicebotRegion}, https (http only for loopback, tests). */
    private Map<VoicebotRegion, String> baseUrls = defaultBaseUrls();

    private Duration connectTimeout = MAX_CONNECT_TIMEOUT;
    /** Limit of the whole exchange (response headers and body). */
    private Duration readTimeout = MAX_READ_TIMEOUT;
    /**
     * Lifetime of a bot slot without release (BE-327): a BACKSTOP only (the slot is released at stream end, escalation,
     * post-call and Twilio's terminal status). It MUST exceed the longest conversation the tenants' agents allow
     * (max conversation duration in ElevenLabs): a call that outlives it loses its slot and the counter under-counts.
     * There is no heartbeat. A slot released late by a stale event of an older attempt of the same CallSid is not
     * distinguished (no generation), which is acceptable because a CallSid is one call.
     */
    private Duration slotTtl = Duration.ofMinutes(45);
    /** Platform ceiling of concurrent bot calls (BE-327); null = no ceiling (accounts per tenant, OD-5). */
    private Integer globalMaxConcurrentCalls;
    /** How long the previous tool secret stays valid after a rotation (BE-322/BE-325). */
    private Duration toolSecretGrace = Duration.ofHours(24);

    /** An empty env value binds as null and means the default (on). */
    public void setEnabled(Boolean enabled) {
        this.enabled = enabled == null || enabled;
    }

    /** Zero or a negative value means no ceiling, as before BE-323. */
    public Integer getGlobalMaxConcurrentCalls() {
        return globalMaxConcurrentCalls != null && globalMaxConcurrentCalls > 0 ? globalMaxConcurrentCalls : null;
    }

    public Map<VoicebotRegion, String> getBaseUrls() {
        return baseUrls;
    }

    /**
     * The only way to obtain an ElevenLabs address: from the region of the tenant, out of the platform map.
     *
     * @throws IllegalArgumentException for a null region or one missing from the map (cannot happen after
     *                                  {@link #validate()}: all enum values are required)
     */
    public URI baseUrl(VoicebotRegion region) {
        String url = region == null ? null : baseUrls.get(region);
        if (url == null) {
            throw new IllegalArgumentException("No ElevenLabs base URL for region " + region);
        }
        return URI.create(url.strip().replaceAll("/+$", ""));
    }

    @PostConstruct
    public void validate() {
        List<String> problems = new ArrayList<>();
        for (VoicebotRegion region : VoicebotRegion.values()) {
            String url = baseUrls.get(region);
            if (url == null || !isSafeBaseUrl(url.strip())) {
                problems.add("voicebot.platform.base-urls." + region
                        + " must be an https URL without path (http only for a loopback host)");
            }
        }
        if (!isWithin(connectTimeout, MAX_CONNECT_TIMEOUT)) {
            problems.add("voicebot.platform.connect-timeout must be above 0 and at most " + MAX_CONNECT_TIMEOUT);
        }
        if (!isWithin(readTimeout, MAX_READ_TIMEOUT)) {
            problems.add("voicebot.platform.read-timeout must be above 0 and at most " + MAX_READ_TIMEOUT);
        }
        if (slotTtl == null || slotTtl.compareTo(MIN_SLOT_TTL) < 0) {
            problems.add("voicebot.platform.slot-ttl must be at least " + MIN_SLOT_TTL
                    + " and longer than the longest agent conversation");
        } else if (slotTtl.compareTo(RECOMMENDED_SLOT_TTL) < 0) {
            log.warn("voicebot.platform.slot-ttl={} is below {}: make sure it exceeds the longest conversation of every "
                    + "tenant's agent, or long calls will lose their slot", slotTtl, RECOMMENDED_SLOT_TTL);
        }
        if (!isWithin(toolSecretGrace, MAX_TOOL_SECRET_GRACE)) {
            problems.add("voicebot.platform.tool-secret-grace must be above 0 and at most " + MAX_TOOL_SECRET_GRACE);
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Invalid voicebot platform configuration: " + String.join("; ", problems));
        }
    }

    private static Map<VoicebotRegion, String> defaultBaseUrls() {
        Map<VoicebotRegion, String> urls = new EnumMap<>(VoicebotRegion.class);
        urls.put(VoicebotRegion.US, "https://api.elevenlabs.io");
        urls.put(VoicebotRegion.EU, "https://api.eu.residency.elevenlabs.io");
        urls.put(VoicebotRegion.IN, "https://api.in.residency.elevenlabs.io");
        urls.put(VoicebotRegion.SG, "https://api.sg.residency.elevenlabs.io");
        return urls;
    }

    private static boolean isWithin(Duration value, Duration max) {
        return value != null && value.isPositive() && value.compareTo(max) <= 0;
    }

    /** The API key travels in a header, so plain http is acceptable only when it does not leave the machine. */
    private static boolean isSafeBaseUrl(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || (uri.getRawPath() != null && !uri.getRawPath().replace("/", "").isEmpty())) {
                return false;
            }
            return "https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && LOOPBACK_HOST.matcher(uri.getHost()).matches());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
