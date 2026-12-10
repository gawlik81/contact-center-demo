package com.contactcenter.domain.voicebot;

import java.util.regex.Pattern;

/**
 * The one rule for an ElevenLabs agent id: the id is typed by the tenant and goes into a URL path, so nothing that could
 * change the path, the query or the host. Used by the config save, the legacy importer, the connection test and the
 * HTTP client.
 */
public final class VoicebotAgentIds {

    public static final int MAX_LENGTH = 100;

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_LENGTH + "}");

    private VoicebotAgentIds() {}

    public static boolean isValid(String agentId) {
        return agentId != null && VALID.matcher(agentId).matches();
    }
}
