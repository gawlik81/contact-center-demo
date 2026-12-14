package com.contactcenter.api.telephony;

import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.twilio.security.RequestValidator;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Verifies the {@code X-Twilio-Signature} header of Twilio webhooks.
 *
 * <p>Twilio signs with HMAC-SHA1, keyed by the auth token of the account that owns the call, over the full
 * callback URL <strong>including the query string</strong>, followed by the POST parameters sorted by name.
 *
 * <p>Accepted keys:
 * <ul>
 *   <li>the platform (global) auth token,</li>
 *   <li>the auth token of the tenant named by {@code ?tenantId=} in the URL, when that tenant has its own
 *       Twilio account. Such a signature authorises that tenant only: a request carrying more than one
 *       {@code tenantId} parameter (query and/or body) is rejected, so handlers cannot bind a different one.</li>
 * </ul>
 * Handlers must still check that call state addressed by {@code CallSid} belongs to that tenant, and may be
 * stricter for {@link SignedBy#TENANT}, whose key the tenant itself chooses.
 */
@Slf4j
@Component
public class TwilioWebhookSignatureVerifier {

  private static final String TENANT_PARAM = "tenantId";
  private static final String WEBHOOK_BASE_PATH = "/api/telephony/webhook/twilio";

  /** Which key verified the request. */
  public enum SignedBy {
    /** Rejected. */
    NONE,
    /** Platform token, which no tenant knows (also reported when validation is disabled in dev). */
    GLOBAL,
    /** Auth token of the tenant named in the URL. */
    TENANT
  }

  private final TwilioProperties twilioProperties;
  private final TenantTwilioConfigService tenantTwilioConfigService;
  private final String appBaseUrl;

  public TwilioWebhookSignatureVerifier(
      TwilioProperties twilioProperties,
      TenantTwilioConfigService tenantTwilioConfigService,
      @Value("${app.base-url:http://localhost:8080}") String appBaseUrl) {
    this.twilioProperties = twilioProperties;
    this.tenantTwilioConfigService = tenantTwilioConfigService;
    this.appBaseUrl = appBaseUrl;
  }

  public SignedBy verify(HttpServletRequest request) {
    if (!twilioProperties.isSignatureValidationEnabled()) {
      log.debug("[TwilioWebhook] Weryfikacja X-Twilio-Signature wyłączona (dev mode).");
      return SignedBy.GLOBAL;
    }

    String signature = request.getHeader("X-Twilio-Signature");
    if (!StringUtils.hasText(signature)) {
      log.warn("[TwilioWebhook] Brak nagłówka X-Twilio-Signature – odrzucam żądanie.");
      return SignedBy.NONE;
    }

    try {
      String[] tenantValues = request.getParameterValues(TENANT_PARAM);
      if (tenantValues != null && tenantValues.length > 1) {
        log.warn("[TwilioWebhook] Odrzucam żądanie z wieloma parametrami tenantId: uri={}",
            request.getRequestURI());
        return SignedBy.NONE;
      }

      Map<String, List<String>> query = parseQuery(request.getQueryString());
      Map<String, String> postParams = postParams(request, query);
      Set<String> urls = candidateUrls(request);

      if (matches(twilioProperties.getAuthToken(), urls, postParams, signature)) {
        return SignedBy.GLOBAL;
      }
      UUID tenantId = queryTenantId(query);
      if (tenantId != null && matches(tenantAuthToken(tenantId), urls, postParams, signature)) {
        return SignedBy.TENANT;
      }

      log.warn("[TwilioWebhook] Nieprawidłowy X-Twilio-Signature dla URL={}. "
          + "Możliwa próba sfałszowania webhooka.", urls.iterator().next());
      return SignedBy.NONE;
    } catch (Exception e) {
      log.error("[TwilioWebhook] Błąd weryfikacji X-Twilio-Signature: {}", e.getMessage(), e);
      return SignedBy.NONE;
    }
  }

  private static boolean matches(String authToken, Set<String> urls, Map<String, String> params,
                                 String signature) {
    // A blank key must never verify anything (and SecretKeySpec rejects an empty one).
    if (!StringUtils.hasText(authToken)) {
      return false;
    }
    RequestValidator validator = new RequestValidator(authToken);
    return urls.stream().anyMatch(url -> validator.validate(url, params, signature));
  }

  private String tenantAuthToken(UUID tenantId) {
    try {
      return tenantTwilioConfigService.getDecryptedConfig(tenantId)
          .map(TenantTwilioConfigDecrypted::authToken)
          .orElse(null);
    } catch (Exception e) {
      log.warn("[TwilioWebhook] Nie udało się odczytać konfiguracji Twilio tenanta {}: {}",
          tenantId, e.getMessage());
      return null;
    }
  }

  /** The tenant named in the URL, only in canonical UUID form so every parser reads the same value. */
  private static UUID queryTenantId(Map<String, List<String>> query) {
    List<String> values = query.get(TENANT_PARAM);
    if (values == null || values.size() != 1) {
      return null;
    }
    try {
      UUID tenantId = UUID.fromString(values.get(0));
      return tenantId.toString().equalsIgnoreCase(values.get(0)) ? tenantId : null;
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  /**
   * URLs Twilio may have been given: TwiML callbacks are built from {@code app.base-url}, REST status callbacks
   * from {@code twilio.status-callback-url}. Both are operator settings; the request's Host is never trusted.
   */
  private Set<String> candidateUrls(HttpServletRequest request) {
    String queryString = request.getQueryString();
    String pathAndQuery = request.getRequestURI() + (queryString != null ? "?" + queryString : "");

    Set<String> urls = new LinkedHashSet<>();
    urls.add(StringUtils.trimTrailingCharacter(appBaseUrl, '/') + pathAndQuery);

    String callbackUrl = twilioProperties.getStatusCallbackUrl();
    if (StringUtils.hasText(callbackUrl)) {
      int queryStart = callbackUrl.indexOf('?');
      String base = StringUtils.trimTrailingCharacter(
          queryStart >= 0 ? callbackUrl.substring(0, queryStart) : callbackUrl, '/');
      if (base.endsWith(WEBHOOK_BASE_PATH)) {
        urls.add(base.substring(0, base.length() - WEBHOOK_BASE_PATH.length()) + pathAndQuery);
      }
    }
    return urls;
  }

  private static Map<String, List<String>> parseQuery(String queryString) {
    Map<String, List<String>> result = new HashMap<>();
    if (queryString == null) {
      return result;
    }
    for (String pair : queryString.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String name = URLDecoder.decode(eq >= 0 ? pair.substring(0, eq) : pair, StandardCharsets.UTF_8);
      String value = eq >= 0 ? URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8) : "";
      result.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
    }
    return result;
  }

  /**
   * {@code getParameterMap()} merges query and body parameters, query values first. Twilio appends only the
   * body parameters to the signed data (the query is already part of the URL).
   */
  private static Map<String, String> postParams(HttpServletRequest request, Map<String, List<String>> query) {
    Map<String, String> params = new HashMap<>();
    request.getParameterMap().forEach((name, values) -> {
      int fromQuery = query.getOrDefault(name, List.of()).size();
      if (values.length > fromQuery) {
        params.put(name, values[fromQuery]);
      }
    });
    return params;
  }
}
