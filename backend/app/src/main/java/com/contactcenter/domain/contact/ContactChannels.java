package com.contactcenter.domain.contact;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Single mapping point between the persisted contact channel ({@code contact.channel}) and the
 * contact type used by the agent desktop (frontend {@code ContactType}: PHONE, EMAIL, SOCIAL).
 *
 * <p>The persisted channel is NOT changed: {@code contact.channel} keeps {@code SOCIAL_FACEBOOK},
 * {@code SOCIAL_INSTAGRAM} and {@code SOCIAL_WHATSAPP} (CHECK constraint from V025, reports,
 * admin metrics matrix, {@code channel} filters, social platform lookup). Only the agent-facing
 * boundaries (WebSocket {@code CONTACT_ASSIGNED.type}, queue updates, {@code assigned-contact})
 * collapse the SOCIAL_* family into {@code SOCIAL} through {@link #toAgentDesktopType(String)}.
 */
public final class ContactChannels {

    /** Agent desktop type for the whole social channel family. */
    public static final String SOCIAL_TYPE = "SOCIAL";

    /** Agent desktop type used when the channel is unknown (null). */
    public static final String DEFAULT_TYPE = "PHONE";

    private static final String SOCIAL_PREFIX = "SOCIAL_";

    // Persisted channels - MUST equal the values allowed by CHECK chk_contact_channel (V025).
    // CHAT is deliberately absent: it is not persisted (BE-201/BE-270). A future chat channel needs a
    // migration of the CHECK first, then an entry here (the parity test fails until both agree).
    public static final String PHONE = "PHONE";
    public static final String EMAIL = "EMAIL";
    public static final String SOCIAL_FACEBOOK = "SOCIAL_FACEBOOK";
    public static final String SOCIAL_INSTAGRAM = "SOCIAL_INSTAGRAM";
    public static final String SOCIAL_WHATSAPP = "SOCIAL_WHATSAPP";

    /** All persisted channel values (mirror of {@code chk_contact_channel}). */
    public static final List<String> PERSISTED_CHANNELS =
            List.of(PHONE, EMAIL, SOCIAL_FACEBOOK, SOCIAL_INSTAGRAM, SOCIAL_WHATSAPP);

    /**
     * Regex for the {@code channel} request filters (contacts list, agent report and its exports): every persisted
     * channel plus the {@code SOCIAL} family value that the filters have always accepted. Compile-time constant so
     * it can be used in {@code @Pattern}. {@code CHAT}/{@code CALL} are NOT accepted (400).
     */
    public static final String FILTER_REGEX =
            "(?:" + PHONE + "|" + EMAIL + "|" + SOCIAL_FACEBOOK + "|" + SOCIAL_INSTAGRAM + "|" + SOCIAL_WHATSAPP
                    + "|" + SOCIAL_TYPE + ")";

    /** Human readable list of {@link #FILTER_REGEX} for validation messages / OpenAPI. */
    public static final String FILTER_VALUES_DESCRIPTION =
            "PHONE, EMAIL, SOCIAL_FACEBOOK, SOCIAL_INSTAGRAM, SOCIAL_WHATSAPP, SOCIAL";

    /** Persisted async channels matched exactly (the SOCIAL family is matched by prefix, see {@link #isSocial}). */
    private static final List<String> ASYNC_EXACT_CHANNELS = List.of(EMAIL);

    private ContactChannels() {
    }

    /**
     * SQL condition for the {@code channel} request filters (contacts list, agent report). The {@code SOCIAL} family
     * value matches every persisted {@code SOCIAL_*} channel via a constant {@code IN (...)} list generated from
     * {@link #PERSISTED_CHANNELS} (btree-friendly, unlike {@code LIKE}); concrete values match
     * exactly via the bind parameter {@code :channel} - the caller must bind it only when
     * {@link #isChannelFamilyFilter} is false. User input is never concatenated into SQL.
     *
     * @param columnExpr trusted SQL column expression (never user input)
     */
    public static String channelFilterSql(String columnExpr, String channel) {
        return isChannelFamilyFilter(channel)
                ? columnExpr + " IN (" + sqlList(c -> isSocial(c)) + ")"
                : columnExpr + " = CAST(:channel AS VARCHAR)";
    }

    /** Quoted, comma separated SQL list of the persisted channels accepted by {@code filter} (constants only). */
    private static String sqlList(java.util.function.Predicate<String> filter) {
        return PERSISTED_CHANNELS.stream().filter(filter).map(c -> "'" + c + "'").collect(Collectors.joining(", "));
    }

    /** True when the filter value is the {@code SOCIAL} family (expanded to the persisted SOCIAL_* values, no bind). */
    public static boolean isChannelFamilyFilter(String channel) {
        return SOCIAL_TYPE.equals(channel);
    }

    /**
     * SQL twin of {@link #isAsync}: boolean expression that is true for async channels. Generated from the same
     * definition ({@link #isAsync} applied to {@link #PERSISTED_CHANNELS}, i.e. an {@code IN} list - no {@code LIKE}) so Java and SQL cannot drift; the
     * Testcontainers parity test ({@code ContactChannelsSqlParityIntegrationTest}) verifies it against every value of
     * {@code chk_contact_channel}. Renders e.g. {@code (c.channel IN ('EMAIL', 'SOCIAL_FACEBOOK', 'SOCIAL_INSTAGRAM', 'SOCIAL_WHATSAPP'))}.
     *
     * @param columnExpr trusted SQL expression for the channel (column, optionally wrapped in COALESCE); it is
     *                   concatenated into SQL, never pass user input
     */
    public static String asyncSqlPredicate(String columnExpr) {
        return "(" + columnExpr + " IN (" + sqlList(ContactChannels::isAsync) + "))";
    }

    /** True for {@code SOCIAL_FACEBOOK}/{@code SOCIAL_INSTAGRAM}/{@code SOCIAL_WHATSAPP} (and plain {@code SOCIAL}). */
    public static boolean isSocial(String channel) {
        return channel != null && (SOCIAL_TYPE.equals(channel) || channel.startsWith(SOCIAL_PREFIX));
    }

    /**
     * True for the channels handled asynchronously by agents (no live audio): EMAIL and SOCIAL_*.
     * {@code CHAT} is NOT a persisted channel ({@code chk_contact_channel} allows PHONE, EMAIL, SOCIAL_*) and is
     * deliberately not treated as async: a dead branch would hide the fact that adding a channel needs a CHECK
     * migration plus a conscious routing/cleanup decision.
     *
     * <p>SQL twin: {@link #asyncSqlPredicate(String)} (used by {@code ContactRepository#routableQueuedPredicate},
     * {@code findStaleQueuedContacts} and the open-async count); BE-270.
     */
    public static boolean isAsync(String channel) {
        return (channel != null && ASYNC_EXACT_CHANNELS.contains(channel)) || isSocial(channel);
    }

    /**
     * Maps a persisted channel to the agent desktop contact type.
     * {@code null} (legacy rows without a channel) maps to {@code PHONE} - the single null contract for
     * every agent-facing boundary; other non-social values are returned unchanged.
     */
    public static String toAgentDesktopType(String channel) {
        if (channel == null) {
            return DEFAULT_TYPE;
        }
        return isSocial(channel) ? SOCIAL_TYPE : channel;
    }
}
