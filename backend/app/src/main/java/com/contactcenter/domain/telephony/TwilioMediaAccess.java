package com.contactcenter.domain.telephony;

import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.twilio.http.TwilioRestClient;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Access to Twilio call recordings on behalf of a tenant: which URL may be requested, with which credentials,
 * and which REST client looks up the related resources.
 *
 * <p>Recording URLs arrive in webhooks, so they are untrusted input. Basic Auth is only handed out for an
 * https Twilio API URL under the account of those same credentials. Callers must not follow redirects.
 */
@Component
public class TwilioMediaAccess {

    /** {@code api.twilio.com} and the regional form {@code api.<edge>.<region>.twilio.com}. */
    private static final Pattern TWILIO_API_HOST = Pattern.compile("api(\\.[a-z0-9-]+)*\\.twilio\\.com");

    private final TwilioProperties twilioProperties;
    private final TenantTwilioConfigService tenantTwilioConfigService;

    public TwilioMediaAccess(TwilioProperties twilioProperties,
                             TenantTwilioConfigService tenantTwilioConfigService) {
        this.twilioProperties = twilioProperties;
        this.tenantTwilioConfigService = tenantTwilioConfigService;
    }

    /** A recording request that passed both rules. */
    public record AuthorizedRequest(URI uri, String authorization) {
    }

    private record Credentials(String accountSid, String authToken) {
    }

    /**
     * Credentials are the tenant's own account when configured, otherwise the platform (global) ones.
     * A failure to read the tenant configuration propagates: it must not silently switch to the platform account.
     *
     * @throws IllegalStateException when the URL is not an https Twilio API URL of the account used,
     *                               or no credentials are configured
     */
    public AuthorizedRequest authorize(String url, UUID tenantId) {
        URI uri = URI.create(url);
        if (!isTwilioMediaUri(uri)) {
            throw new IllegalStateException("Refusing to download a recording from a non-Twilio URL: scheme="
                    + uri.getScheme() + ", host=" + uri.getHost());
        }
        Credentials credentials = credentials(tenantId);
        if (!isUnderAccount(uri.getRawPath(), credentials.accountSid())) {
            throw new IllegalStateException(
                    "Refusing to download a recording outside the Twilio account of the credentials used");
        }
        String pair = credentials.accountSid() + ":" + credentials.authToken();
        return new AuthorizedRequest(uri,
                "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * REST client for the tenant's own account (API key preferred, as in the telephony adapter).
     *
     * @return empty when the tenant uses the platform account
     */
    public Optional<TwilioRestClient> tenantRestClient(UUID tenantId) {
        return tenantTwilioConfigService.getDecryptedConfig(tenantId).flatMap(config -> {
            if (!StringUtils.hasText(config.accountSid())) {
                return Optional.empty();
            }
            if (StringUtils.hasText(config.apiKeySid()) && StringUtils.hasText(config.apiKeySecret())) {
                return Optional.of(new TwilioRestClient.Builder(config.apiKeySid(), config.apiKeySecret())
                        .accountSid(config.accountSid())
                        .build());
            }
            if (StringUtils.hasText(config.authToken())) {
                return Optional.of(new TwilioRestClient.Builder(config.accountSid(), config.authToken()).build());
            }
            return Optional.empty();
        });
    }

    /** Overridable only so that tests can serve recordings from a local HTTP server. */
    protected boolean isTwilioMediaUri(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme())
                && uri.getRawUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == 443)
                && uri.getHost() != null
                && TWILIO_API_HOST.matcher(uri.getHost().toLowerCase(Locale.ROOT)).matches();
    }

    /** No dot segments or percent-encoding, so the server cannot resolve the path to another account. */
    private static boolean isUnderAccount(String rawPath, String accountSid) {
        String prefix = "/2010-04-01/Accounts/" + accountSid + "/";
        return rawPath != null
                && rawPath.regionMatches(true, 0, prefix, 0, prefix.length())
                && !rawPath.contains("..")
                && !rawPath.contains("%");
    }

    private Credentials credentials(UUID tenantId) {
        TenantTwilioConfigDecrypted config = tenantId == null
                ? null
                : tenantTwilioConfigService.getDecryptedConfig(tenantId).orElse(null);
        if (config != null && StringUtils.hasText(config.accountSid()) && StringUtils.hasText(config.authToken())) {
            return new Credentials(config.accountSid(), config.authToken());
        }
        String accountSid = twilioProperties.getAccountSid();
        String authToken = twilioProperties.getAuthToken();
        if (!StringUtils.hasText(accountSid) || !StringUtils.hasText(authToken)) {
            throw new IllegalStateException(
                    "Brak konfiguracji Twilio credentials (twilio.account-sid / twilio.auth-token). "
                    + "Ustaw zmienne środowiskowe TWILIO_ACCOUNT_SID i TWILIO_AUTH_TOKEN.");
        }
        return new Credentials(accountSid, authToken);
    }
}
