package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.MobileAccessDeniedException;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import com.contactcenter.domain.tenant.PushCredentialService;
import com.contactcenter.domain.tenant.PushCredentialService.FcmCredentialRef;
import com.contactcenter.domain.tenant.ResolvedTwilioAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-352: decoding of the issued Voice token (claims from ONE account) and the device guards. Fake keys only. */
@DisplayName("MobileVoiceTokenService (BE-352)")
class MobileVoiceTokenServiceTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID INSTALLATION = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID SID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String IDENTITY = MobileVoiceIdentity.generate(USER, INSTALLATION);
    private static final String ACCOUNT_SID = "ACfake00000000000000000000000000aa";
    private static final String KEY_SID = "SKfake00000000000000000000000000bb";
    private static final String KEY_SECRET = "fake-key-secret-fake-key-secret-1234";
    private static final String CREDENTIAL_SID = "CRfake00000000000000000000000000cc";
    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private MobileDeviceService devices;
    private PushCredentialService credentials;
    private MobileVoiceTokenService service;
    private SimpleMeterRegistry meters;

    @BeforeEach
    void setUp() {
        devices = mock(MobileDeviceService.class);
        credentials = mock(PushCredentialService.class);
        meters = new SimpleMeterRegistry();
        service = new MobileVoiceTokenService(devices, credentials, Clock.fixed(NOW, ZoneOffset.UTC), meters);
        when(devices.findActiveDevice(TENANT, USER, INSTALLATION)).thenReturn(Optional.of(device(SID, "ANDROID")));
        ResolvedTwilioAccount account = new ResolvedTwilioAccount(ResolvedTwilioAccount.Source.TENANT, ACCOUNT_SID,
                "unused", KEY_SID, KEY_SECRET, "APfake000000000000000000000000dd", "CRfake0000000000000000000000other", NOW);
        when(credentials.requireFcmCredential(TENANT)).thenReturn(new FcmCredentialRef(CREDENTIAL_SID, account));
    }

    private static MobileDeviceView device(UUID sid, String platform) {
        return new MobileDeviceView(UUID.randomUUID(), USER, INSTALLATION, platform, IDENTITY, sid, "1", "14", "Pixel",
                NOW, NOW);
    }

    private static String payload(String jwt) {
        return new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
    }

    private static String field(String json, String regex) {
        Matcher m = Pattern.compile(regex).matcher(json);
        assertThat(m.find()).as("pattern %s in %s", regex, json).isTrue();
        return m.group(1);
    }

    @Test
    @DisplayName("claimy tokenu pochodzą z jednego konta: iss/sub/identity/push sid/incoming/ttl, bez outgoing; podpis HS256")
    void tokenClaimsFromOneAccount() throws Exception {
        var issued = service.issue(TENANT, USER, SID, INSTALLATION, " android ");

        String[] parts = issued.token().split("\\.");
        String json = payload(issued.token());
        assertThat(field(json, "\"iss\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(KEY_SID);
        assertThat(field(json, "\"sub\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(ACCOUNT_SID);
        assertThat(field(json, "\"identity\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(IDENTITY);
        assertThat(field(json, "\"push_credential_sid\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(CREDENTIAL_SID);
        assertThat(json).containsPattern("\"incoming\"\\s*:\\s*\\{\\s*\"allow\"\\s*:\\s*true");
        assertThat(json).doesNotContain("outgoing").doesNotContain("application_sid");
        long exp = Long.parseLong(field(json, "\"exp\"\\s*:\\s*(\\d+)"));
        // Twilio stamps exp with the wall clock (not our fixed test clock): TTL 3600 s from now, with tolerance
        assertThat(exp - Instant.now().getEpochSecond()).isBetween(3600L - 60, 3600L + 5);

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8)));
        assertThat(parts[2]).isEqualTo(signature);

        assertThat(issued.identity()).isEqualTo(IDENTITY);
        assertThat(issued.ttlSeconds()).isEqualTo(3600);
        assertThat(issued.expiresAt()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(issued.toString()).doesNotContain(issued.token());
        verify(devices).touchLastSeen(TENANT, USER, INSTALLATION);
    }

    private void assertDenied(Runnable call, MobileAccessDeniedException.Code code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(MobileAccessDeniedException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
        assertThat(meters.get(MobileVoiceTokenService.METRIC_DENIED).tag("code", code.name()).counter().count())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("brak żywego urządzenia przy włączonej aplikacji: MOBILE_DEVICE_NOT_ACTIVE, poświadczenia nietknięte")
    void noActiveDevice() {
        when(devices.findActiveDevice(TENANT, USER, INSTALLATION)).thenReturn(Optional.empty());
        when(devices.isMobileAppEnabled(TENANT)).thenReturn(true);
        assertDenied(() -> service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID"),
                MobileAccessDeniedException.Code.MOBILE_DEVICE_NOT_ACTIVE);
        verify(credentials, never()).requireFcmCredential(any());
    }

    @Test
    @DisplayName("brak żywego urządzenia, bo administrator wyłączył aplikację: MOBILE_APP_DISABLED")
    void appDisabled() {
        when(devices.findActiveDevice(TENANT, USER, INSTALLATION)).thenReturn(Optional.empty());
        when(devices.isMobileAppEnabled(TENANT)).thenReturn(false);
        assertDenied(() -> service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID"),
                MobileAccessDeniedException.Code.MOBILE_APP_DISABLED);
        verify(credentials, never()).requireFcmCredential(any());
    }

    @Test
    @DisplayName("urządzenie z innej rodziny sesji: MOBILE_DEVICE_SESSION_MISMATCH")
    void otherSessionFamily() {
        assertDenied(() -> service.issue(TENANT, USER, UUID.randomUUID(), INSTALLATION, "ANDROID"),
                MobileAccessDeniedException.Code.MOBILE_DEVICE_SESSION_MISMATCH);
        verify(credentials, never()).requireFcmCredential(any());
    }

    @Test
    @DisplayName("platforma inna niż urządzenia: MOBILE_DEVICE_NOT_ACTIVE; nieobsługiwana: 422; brak sid: 422")
    void platformAndSessionValidation() {
        assertThatThrownBy(() -> service.issue(TENANT, USER, SID, INSTALLATION, "IOS"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.issue(TENANT, USER, SID, INSTALLATION, null))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.issue(TENANT, USER, null, INSTALLATION, "ANDROID"))
                .isInstanceOf(BusinessValidationException.class);
        when(devices.findActiveDevice(TENANT, USER, INSTALLATION)).thenReturn(Optional.of(device(SID, "IOS")));
        assertDenied(() -> service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID"),
                MobileAccessDeniedException.Code.MOBILE_DEVICE_NOT_ACTIVE);
    }

    /** Fully distinct fake accounts: nothing but the returned reference may leak into the token. */
    private static ResolvedTwilioAccount account(ResolvedTwilioAccount.Source source, String tag, String ownFcmSid) {
        return new ResolvedTwilioAccount(source, "AC" + tag + "-account-" + tag, "unused-" + tag,
                "SK" + tag + "-key-" + tag, "secret-" + tag + "-secret-" + tag + "-1234567890-abcdefghijklmnop",
                "AP" + tag + "-app-" + tag, ownFcmSid, NOW);
    }

    private static boolean hmacMatches(String jwt, String secret) throws Exception {
        String[] parts = jwt.split("\\.");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return parts[2].equals(Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    @DisplayName("konto GLOBAL (pushCredentialSidFcm = null): push sid z ref.credentialSid(), iss/sub/HMAC tylko z tego konta")
    void globalAccountUsesReferenceCredential() throws Exception {
        ResolvedTwilioAccount global = account(ResolvedTwilioAccount.Source.GLOBAL, "g1", null);
        ResolvedTwilioAccount other = account(ResolvedTwilioAccount.Source.TENANT, "t2", "CRother000000000000000000000000ee");
        when(credentials.requireFcmCredential(TENANT)).thenReturn(new FcmCredentialRef("CRglobal0000000000000000000000ff", global));

        String jwt = service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID").token();
        String json = payload(jwt);

        assertThat(field(json, "\"push_credential_sid\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo("CRglobal0000000000000000000000ff");
        assertThat(field(json, "\"iss\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(global.apiKeySid());
        assertThat(field(json, "\"sub\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(global.accountSid());
        assertThat(hmacMatches(jwt, global.apiKeySecret())).isTrue();
        assertThat(hmacMatches(jwt, other.apiKeySecret())).isFalse();
        assertThat(json).doesNotContain(other.accountSid()).doesNotContain(other.apiKeySid())
                .doesNotContain("CRother");
    }

    @Test
    @DisplayName("dwa różne konta: token niesie wyłącznie pola konta zwróconego przez requireFcmCredential")
    void twoDistinctAccountsNeverMix() throws Exception {
        ResolvedTwilioAccount a = account(ResolvedTwilioAccount.Source.TENANT, "a1", "CRtenantA0000000000000000000000aa");
        ResolvedTwilioAccount b = account(ResolvedTwilioAccount.Source.GLOBAL, "b2", null);
        UUID otherTenant = UUID.randomUUID();
        when(devices.findActiveDevice(otherTenant, USER, INSTALLATION)).thenReturn(Optional.of(device(SID, "ANDROID")));
        when(credentials.requireFcmCredential(TENANT)).thenReturn(new FcmCredentialRef("CRcredA00000000000000000000000aa", a));
        when(credentials.requireFcmCredential(otherTenant)).thenReturn(new FcmCredentialRef("CRcredB00000000000000000000000bb", b));

        String jwtA = service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID").token();
        String jwtB = service.issue(otherTenant, USER, SID, INSTALLATION, "ANDROID").token();

        assertThat(field(payload(jwtA), "\"iss\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(a.apiKeySid());
        assertThat(field(payload(jwtA), "\"sub\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(a.accountSid());
        assertThat(field(payload(jwtA), "\"push_credential_sid\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo("CRcredA00000000000000000000000aa");
        assertThat(hmacMatches(jwtA, a.apiKeySecret())).isTrue();
        assertThat(hmacMatches(jwtA, b.apiKeySecret())).isFalse();
        assertThat(field(payload(jwtB), "\"iss\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(b.apiKeySid());
        assertThat(field(payload(jwtB), "\"sub\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo(b.accountSid());
        assertThat(field(payload(jwtB), "\"push_credential_sid\"\\s*:\\s*\"([^\"]+)\"")).isEqualTo("CRcredB00000000000000000000000bb");
        assertThat(hmacMatches(jwtB, b.apiKeySecret())).isTrue();
        assertThat(hmacMatches(jwtB, a.apiKeySecret())).isFalse();
    }

    @Test
    @DisplayName("licznik wydanych tokenów")
    void issuedCounter() {
        service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID");
        assertThat(meters.get(MobileVoiceTokenService.METRIC_ISSUED).counter().count()).isEqualTo(1);
    }

    @Test
    @DisplayName("brak Push Credential / API key: wyjątek PUSH_* propagowany, token nie powstaje")
    void credentialErrorsPropagate() {
        when(credentials.requireFcmCredential(TENANT))
                .thenThrow(new PushCredentialException(Code.PUSH_NOT_CONFIGURED, "none"));
        assertThatThrownBy(() -> service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID"))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
        verify(devices, never()).touchLastSeen(any(), any(), any());
        assertThat(meters.get(MobileVoiceTokenService.METRIC_DENIED).tag("code", "PUSH_NOT_CONFIGURED").counter()
                .count()).isEqualTo(1);
    }

    @Test
    @DisplayName("błąd zapisu last_seen nie blokuje tokenu")
    void touchFailureIgnored() {
        when(devices.touchLastSeen(TENANT, USER, INSTALLATION)).thenThrow(new IllegalStateException("db"));
        assertThat(service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID").token()).isNotBlank();
    }

    @Test
    @DisplayName("nieoczekiwany błąd przy budowie tokenu: licznik error, wyjątek propagowany, brak issued/denied")
    void unexpectedErrorCounted() {
        when(credentials.requireFcmCredential(TENANT)).thenThrow(new IllegalStateException("boom"));
        assertThatThrownBy(() -> service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(meters.get(MobileVoiceTokenService.METRIC_ERROR).counter().count()).isEqualTo(1);
        assertThat(meters.find(MobileVoiceTokenService.METRIC_ISSUED).counter()).isNull();
    }

    @Test
    @DisplayName("odmowy i błędy walidacji nie zwiększają licznika error")
    void expectedOutcomesNotCountedAsErrors() {
        assertThatThrownBy(() -> service.issue(TENANT, USER, SID, INSTALLATION, "WINDOWS"))
                .isInstanceOf(com.contactcenter.domain.exception.BusinessValidationException.class);
        assertThat(meters.find(MobileVoiceTokenService.METRIC_ERROR).counter()).isNull();
    }
}
