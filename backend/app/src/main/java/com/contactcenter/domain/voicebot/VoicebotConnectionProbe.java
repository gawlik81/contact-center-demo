package com.contactcenter.domain.voicebot;

/**
 * Read-only check of the credentials against the voicebot provider (BE-330): one request that registers no call and
 * costs nothing. Implementations never log or expose the API key or the provider's response.
 */
public interface VoicebotConnectionProbe {

    enum Outcome { OK, UNAUTHORIZED, AGENT_NOT_FOUND, TIMEOUT, UNREACHABLE, RATE_LIMITED, UNKNOWN }

    /**
     * The only fields read from the agent of the provider.
     *
     * @param agentConcurrencyLimit null when the agent has no limit of its own
     */
    record AgentSettings(boolean postCallWebhook, boolean transcriptEvent, boolean burstingEnabled,
                         boolean queueingEnabled, Integer agentConcurrencyLimit) {}

    /** @param agent null unless {@code outcome} is {@link Outcome#OK} */
    record Result(Outcome outcome, AgentSettings agent) {

        public static Result failed(Outcome outcome) {
            return new Result(outcome, null);
        }
    }

    /**
     * @param region  decides the address (platform map); never a URL from the tenant
     * @param agentId already validated: letters, digits, {@code _} and {@code -} only
     * @return never null; every failure is an outcome, not an exception
     */
    Result probe(VoicebotRegion region, String apiKey, String agentId);
}
