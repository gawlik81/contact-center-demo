package com.contactcenter.domain.voicebot.elevenlabs;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Configuration of the ElevenLabs voicebot PoC (EPIC-34, BE-304). All values come from environment variables.
 *
 * <p>Off by default. With {@code enabled=true} an incomplete or invalid configuration stops the application at
 * startup (no silent "disabled" mode). {@code toolSecret} authenticates the agent's webhook tools (BE-306).
 * {@code webhookSecret} (post-call webhook, BE-307) is optional: ElevenLabs generates it when the webhook is created,
 * so the application starts without it and rejects post-call deliveries until it is set.
 *
 * <p>Deliberately no {@code toString()} - the instance holds secrets.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "elevenlabs.poc")
public class ElevenLabsPocProperties {

    /** Upper limits from BE-304: Twilio is waiting for the voice webhook while we call ElevenLabs. */
    static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration MAX_READ_TIMEOUT = Duration.ofSeconds(4);

    /** An illegal character in a header value would make the JDK HTTP client echo the key in its exception. */
    private static final Pattern HEADER_SAFE = Pattern.compile("[\\x21-\\x7E]+");

    /** The tool secret is the only authentication of a public endpoint. */
    static final int MIN_TOOL_SECRET_LENGTH = 32;

    /** Literal hosts only - no DNS lookup. */
    private static final Pattern LOOPBACK_HOST =
            Pattern.compile("(?i)localhost|127(\\.\\d{1,3}){3}|\\[::1]");

    private boolean enabled = false;
    /** The single tenant whose VOICEBOT nodes are handled by ElevenLabs. */
    private UUID tenantId;
    private String agentId;
    private String apiKey;
    private String toolSecret;
    private String webhookSecret;
    private String baseUrl = "https://api.elevenlabs.io";
    private Duration connectTimeout = MAX_CONNECT_TIMEOUT;
    /** Limit of the whole exchange (response headers and body). */
    private Duration readTimeout = MAX_READ_TIMEOUT;

    /** An empty ELEVENLABS_POC_ENABLED binds as null and means off, as in {@link ElevenLabsPocEnabledCondition}. */
    public void setEnabled(Boolean enabled) {
        this.enabled = Boolean.TRUE.equals(enabled);
    }

    @PostConstruct
    void validate() {
        if (!enabled) {
            return;
        }
        apiKey = apiKey == null ? null : apiKey.strip();
        agentId = agentId == null ? null : agentId.strip();
        toolSecret = toolSecret == null ? null : toolSecret.strip();

        List<String> problems = new ArrayList<>();
        if (tenantId == null) {
            problems.add("ELEVENLABS_POC_TENANT_ID is missing");
        }
        if (agentId == null || agentId.isEmpty()) {
            problems.add("ELEVENLABS_AGENT_ID is missing");
        }
        if (apiKey == null || apiKey.isEmpty()) {
            problems.add("ELEVENLABS_API_KEY is missing");
        } else if (!HEADER_SAFE.matcher(apiKey).matches()) {
            problems.add("ELEVENLABS_API_KEY contains characters not allowed in an HTTP header");
        }
        if (toolSecret == null || toolSecret.isEmpty()) {
            problems.add("ELEVENLABS_TOOL_SECRET is missing");
        } else if (toolSecret.length() < MIN_TOOL_SECRET_LENGTH || !HEADER_SAFE.matcher(toolSecret).matches()) {
            problems.add("ELEVENLABS_TOOL_SECRET must be at least " + MIN_TOOL_SECRET_LENGTH
                    + " printable ASCII characters without spaces");
        }
        if (!isSafeBaseUrl(baseUrl)) {
            problems.add("ELEVENLABS_BASE_URL must be an https URL (http only for a loopback host)");
        }
        if (!isWithin(connectTimeout, MAX_CONNECT_TIMEOUT)) {
            problems.add("ELEVENLABS_CONNECT_TIMEOUT must be above 0 and at most " + MAX_CONNECT_TIMEOUT.toSeconds() + "s");
        }
        if (!isWithin(readTimeout, MAX_READ_TIMEOUT)) {
            problems.add("ELEVENLABS_READ_TIMEOUT must be above 0 and at most " + MAX_READ_TIMEOUT.toSeconds() + "s");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException(
                    "elevenlabs.poc.enabled=true but the configuration is invalid: " + String.join("; ", problems));
        }
    }

    private static boolean isWithin(Duration value, Duration max) {
        return value != null && value.isPositive() && value.compareTo(max) <= 0;
    }

    /** The API key travels in a header, so plain http is acceptable only when it does not leave the machine. */
    private static boolean isSafeBaseUrl(String url) {
        if (url == null) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null) {
                return false;
            }
            return "https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && LOOPBACK_HOST.matcher(uri.getHost()).matches());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
