package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.VoicebotConnectionProbe;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

/**
 * {@link VoicebotConnectionProbe} of ElevenLabs: {@code GET /v1/convai/agents/{agent_id}} (BE-318). The response holds
 * the prompt, tools and owner data of the agent: only the narrow fields of {@link AgentSettings} are read, the body is
 * neither logged nor passed on (not even in an exception - parser messages quote their input).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ElevenLabsConnectionProbe implements VoicebotConnectionProbe {

    private static final String TRANSCRIPT_EVENT = "transcript";

    private final ElevenLabsClient client;
    private final ObjectMapper objectMapper;

    @Override
    public Result probe(VoicebotRegion region, String apiKey, String agentId) {
        HttpResponse<String> response;
        try {
            response = client.fetchAgent(region, apiKey, agentId);
        } catch (ElevenLabsException e) {
            log.debug("[ElevenLabsConnectionProbe] {}", e.getMessage());
            return Result.failed(transportOutcome(e.getCause()));
        } catch (RuntimeException e) {
            // class name only: nothing guarantees that the message is free of request data
            log.warn("[ElevenLabsConnectionProbe] Unexpected failure: {}", e.getClass().getSimpleName());
            return Result.failed(Outcome.UNKNOWN);
        }
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return read(response.body());
        }
        log.debug("[ElevenLabsConnectionProbe] get-agent returned HTTP {}", status);
        return Result.failed(switch (status) {
            case 401, 403 -> Outcome.UNAUTHORIZED;
            case 404 -> Outcome.AGENT_NOT_FOUND;
            case 429 -> Outcome.RATE_LIMITED;
            case 502, 503, 504 -> Outcome.UNREACHABLE;
            default -> Outcome.UNKNOWN;
        });
    }

    private static Outcome transportOutcome(Throwable cause) {
        if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException) {
            return Outcome.TIMEOUT;
        }
        return cause instanceof IOException ? Outcome.UNREACHABLE : Outcome.UNKNOWN;
    }

    private Result read(String body) {
        JsonNode agent;
        try {
            agent = objectMapper.readTree(body);
        } catch (JacksonException e) {
            return Result.failed(Outcome.UNKNOWN);
        }
        if (agent.path("agent_id").asString("").isEmpty()) {
            return Result.failed(Outcome.UNKNOWN);
        }
        JsonNode settings = agent.path("platform_settings");
        JsonNode webhooks = settings.path("workspace_overrides").path("webhooks");
        boolean transcript = false;
        for (JsonNode event : webhooks.path("events")) {
            transcript |= TRANSCRIPT_EVENT.equals(event.asString(""));
        }
        JsonNode limit = settings.path("call_limits").path("agent_concurrency_limit");
        // -1 = no limit of the agent
        Integer concurrencyLimit = limit.isIntegralNumber() && limit.canConvertToInt() && limit.asInt() >= 0 ? limit.asInt() : null;
        return new Result(Outcome.OK, new AgentSettings(
                !webhooks.path("post_call_webhook_id").asString("").isEmpty(),
                transcript,
                settings.path("call_limits").path("bursting_enabled").asBoolean(false),
                settings.path("queueing_config").path("enabled").asBoolean(false),
                concurrencyLimit));
    }
}
