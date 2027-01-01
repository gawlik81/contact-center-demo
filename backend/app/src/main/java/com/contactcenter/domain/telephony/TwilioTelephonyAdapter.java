package com.contactcenter.domain.telephony;

import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.tenant.TwilioConfigChangedEvent;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndMode;
import com.contactcenter.domain.telephony.ringfirst.AgentLegException;
import com.contactcenter.domain.telephony.ringfirst.AgentLegHandle;
import com.contactcenter.domain.telephony.ringfirst.AgentLegRequest;
import com.contactcenter.domain.telephony.ringfirst.AgentLegSnapshot;
import com.contactcenter.domain.telephony.ringfirst.RingFirstProperties;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.routing.DirectAgentAssignmentMessage;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.customer.CustomerCliResult;
import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.domain.recording.TwilioRecordingDownloadService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.infrastructure.config.RedisConfig;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.PhoneMasking;
import com.contactcenter.security.TenantContext;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.twilio.exception.ApiConnectionException;
import com.twilio.exception.ApiException;
import com.twilio.http.TwilioRestClient;
import com.twilio.base.ResourceSet;
import com.twilio.rest.api.v2010.account.Call;
import com.twilio.rest.api.v2010.account.Conference;
import com.twilio.rest.api.v2010.account.IncomingPhoneNumber;
import com.twilio.rest.api.v2010.account.call.Recording;
import com.twilio.rest.api.v2010.account.conference.Participant;
import com.twilio.type.PhoneNumber;
import com.twilio.type.Twiml;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Implementacja adaptera telefonii oparta na Twilio Programmable Voice REST API.
 *
 * <p>Aktywna gdy {@code twilio.enabled=true}. Oznaczona jako {@code @Primary},
 * dzięki czemu zastępuje {@link MockTelephonyAdapter} gdy Twilio jest włączone.
 * Gdy {@code twilio.enabled=false} (domyślnie), ten bean nie jest tworzony,
 * a {@link MockTelephonyAdapter} pozostaje jedyną implementacją.
 *
 * <h2>Stan sesji</h2>
 * <p>Stan sesji połączeń jest przechowywany w Redis (klucz: {@code call-session:{callSid}}, TTL 24h).
 * Twilio jest źródłem prawdy o statusie połączenia – zmiany statusu docierają
 * przez webhook ({@code POST /api/telephony/webhook/twilio}) i aktualizują sesję w Redis.
 * Przechowywanie w Redis zapewnia przeżycie restartu aplikacji i poprawną obsługę
 * callbacków Twilio docierających do ~2 min po zakończeniu rozmowy.
 *
 * <h2>Hold/Mute</h2>
 * <p>Hold realizowany przez Twilio Conference Participant API ({@code hold=true/false} na nodze klienta).
 * Mute realizowany przez Twilio Conference Participant API ({@code muted=true/false} na nodze agenta).
 * Obie operacje wyszukują aktywną konferencję po friendly name ({@code contact-{contactId}})
 * i aktualizują odpowiedniego uczestnika przez {@link com.twilio.rest.api.v2010.account.conference.Participant#updater(String, String)}.
 *
 * <h2>Transfer</h2>
 * <p>Blind transfer: przekierowanie przez aktualizację TwiML z {@code <Dial>}.
 * Attended transfer: inicjacja nowego połączenia wychodzącego do target,
 * następnie {@link #bridgeCalls} łączy obie nogi przez {@code <Conference>}.
 *
 * <h2>Bezpieczeństwo wątków</h2>
 * <p>Twilio SDK jest thread-safe. Operacje Redis przez {@code RedisTemplate} są thread-safe.
 */
@Slf4j
@Primary
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "twilio.enabled", havingValue = "true")
public class TwilioTelephonyAdapter implements TelephonyAdapter {

  /** The numeric {@code code} of a Twilio REST error body. */
  private static final java.util.regex.Pattern TWILIO_ERROR_CODE =
      java.util.regex.Pattern.compile("\"code\"\\s*:\\s*(\\d+)");

  /** Prefix klucza Redis dla sesji połączeń: {@code call-session:{callSid}}. */
  private static final String SESSION_KEY_PREFIX = "call-session:";
  /** BE-360: {@code <prefix><tenantId>:<contactId>} - CALL_HANGUP agent-leg-failed was sent. */
  private static final String AGENT_FAILURE_HANGUP_PREFIX = "call-hangup-reported:";
  private static final java.time.Duration AGENT_FAILURE_HANGUP_TTL = java.time.Duration.ofHours(24);
  /** BE-360: {@code <prefix><tenantId>:<contactId>} - giving the call up started and has not finished. */
  private static final String ABORT_PENDING_PREFIX = "call-abort-pending:";
  private static final String ABORT_AGENT_FAILED = "failed";
  private static final String ABORT_AGENT_LEFT = "left";
  /** Twilio 21220: the call is not in progress any more. */
  private static final int CALL_NOT_IN_PROGRESS_CODE = 21220;

  /** KEYS: marker. ARGV: value, ttl ms (used only when the marker does not exist yet). */
  private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> MARK_ABORT_FAILED_SCRIPT =
      new org.springframework.data.redis.core.script.DefaultRedisScript<>("""
          if redis.call('SET', KEYS[1], ARGV[1], 'XX', 'KEEPTTL') then return 1 end
          redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
          return 1
          """, Long.class);

  /**
   * Prefix klucza Redis dla sesji IVR: {@code ivr:session:{callSid}} (zob. {@code IvrEngineService}).
   *
   * <p>Gdy klient rozłączy się będąc jeszcze w drzewie IVR (przed dotarciem do węzła HANGUP
   * lub QUEUE_TRANSFER, które same usuwają sesję IVR), webhook StatusCallback z końcowym
   * statusem (completed/canceled/...) jest jedynym sygnałem zakończenia połączenia –
   * dlatego sprzątamy też ewentualną osieroconą sesję IVR, aby liczniki RT
   * (np. "połączenia w IVR" na dashboardzie supervisora) nie pozostawały zawyżone do TTL.
   */
  private static final String IVR_SESSION_KEY_PREFIX = "ivr:session:";

  /**
   * Indeks odwrotny: {@code contact-session-index:{contactId}} → Twilio CallSid (String).
   *
   * <p>Pozwala znaleźć sesję Redis po UUID kontaktu (DB) gdy frontend przekazuje {@code contactId}
   * zamiast {@code callSid}. Indeks jest tworzony atomowo w {@link #saveSession} za każdym razem
   * gdy {@link CallSession#getContactId()} nie jest null. Dzięki temu {@link #requireSession}
   * może znaleźć właściwy {@code callSid} nawet gdy {@code channel_metadata->>'sip_call_id'}
   * jest tymczasowo null w bazie danych (race condition / błąd zapisu DB).
   */
  private static final String CONTACT_SESSION_INDEX_PREFIX = "contact-session-index:";

  /** Redis: a bridge reached the customer redirect and its outcome is not recorded yet ({consultation leg}). */
  private static final String BRIDGE_ATTEMPT_PREFIX = "consult-bridge-attempt:";
  /** The same note found by the original leg, value = the consultation leg. */
  private static final String BRIDGE_ATTEMPT_BY_CALL_PREFIX = "consult-bridge-attempt-by-call:";
  private static final int BRIDGE_VERIFY_ATTEMPTS = 3;
  private static final java.util.Set<String> OPEN_CONTACT_STATUSES =
      java.util.Set.of("ACTIVE", "ON_HOLD", "ASSIGNED", "QUEUED");

  /** Pause between looks for the customer after a redirect without an answer. */
  @Value("${twilio.bridge-verify-delay-ms:500}")
  private long bridgeVerifyDelayMs;

  private final TwilioProperties twilioProperties;
  private final TelephonyEventPublisher eventPublisher;
  private final CustomerService customerService;
  private final TenantService tenantService;
  private final RedisTemplate<String, Object> redisTemplate;
  /** Używany wyłącznie dla prostych kluczy String (indeks odwrotny contactId → callSid). */
  private final StringRedisTemplate stringRedisTemplate;
  private final TwilioRecordingDownloadService recordingDownloadService;
  private final TenantTwilioConfigService tenantTwilioConfigService;
  private final ContactEventService contactEventService;
  /** Repozytorium kolejek – wymagane do lookup kolejki przy transferze QUEUE. */
  private final QueueService queueService;
  /** Używany do publikacji eventu contact.queued po transferze do kolejki. */
  private final RabbitTemplate rabbitTemplate;
  /** CLI lookup – rozpoznawanie klienta po numerze telefonu (użyty przy CALL_TRANSFER_CONSULT). */
  private final CliLookupService cliLookupService;
  /**
   * Wymagany do ustawiania statusu Agent2 na AVAILABLE po anulowaniu konsultacji.
   *
   * <p>Wstrzyknięty przez setter z {@code @Lazy} aby uniknąć circular dependency:
   * TwilioTelephonyAdapter → UserService → ContactService → TelephonyAdapter (→ TwilioTelephonyAdapter).
   */
  private UserService userService;

  /**
   * Wstrzyknięty przez setter z {@code @Lazy} aby uniknąć circular dependency:
   * ContactServiceImpl → TelephonyAdapter (TwilioTelephonyAdapter) → ContactService.
   */
  private ContactService contactService;

  /**
   * BE-355: the single builder/parser of agent Voice identities. Setter injection (the class has a positional
   * {@code @RequiredArgsConstructor} that many tests call). REQUIRED in production: there is no silent fallback to
   * the WEB address (the owner forbade ringing a MOBILE agent's browser), a missing resolver fails the call with
   * {@link IllegalStateException}. Tests that reach a dial or a transfer set a mock.
   */
  private AgentVoiceAddressResolver voiceAddressResolver;

  @Autowired
  public void setVoiceAddressResolver(AgentVoiceAddressResolver voiceAddressResolver) {
    this.voiceAddressResolver = voiceAddressResolver;
  }

  /**
   * BE-355 (S1): used by the adapter to repair a stale MOBILE column after the resolver found no target. Outside the
   * resolver and its transaction: {@code get} takes the agent lock FIRST and only then sweeps (BE-353 M1), so calling
   * it after the sweep inside the resolver's transaction would invert the order. Best effort: the attempt that found
   * no target stays "no target" (owner decision), every failure is only logged.
   */
  private AgentVoiceEndpointService agentVoiceEndpointService;

  @Autowired
  public void setAgentVoiceEndpointService(AgentVoiceEndpointService agentVoiceEndpointService) {
    this.agentVoiceEndpointService = agentVoiceEndpointService;
  }

  /**
   * BE-356: ring-first coordinator, told when the customer's call ends so that it ends the agent leg of a MOBILE agent
   * with the right Twilio status. REQUIRED in production ({@code @Lazy} setter, because the coordinator itself needs
   * this adapter): a missing coordinator would silently leave a ringing phone nobody ends. Tests that build the adapter
   * by hand must call the setter; {@link #requireRingFirst()} fails loudly otherwise.
   */
  private RingFirstService ringFirst;

  @Lazy
  @Autowired
  public void setRingFirstService(RingFirstService ringFirst) {
    this.ringFirst = java.util.Objects.requireNonNull(ringFirst, "ringFirst");
  }

  /**
   * BE-359: remembers which kind of address (phone / browser) a call was really dialled to, for the paths that do not go
   * through ring-first (manual, dialer, callback). REQUIRED ({@code @Lazy} setter, like ring-first).
   */
  private MobileAfterContactService mobileAfterContact;

  @Lazy
  @Autowired
  public void setMobileAfterContactService(MobileAfterContactService service) {
    this.mobileAfterContact = Objects.requireNonNull(service, "mobileAfterContact");
  }

  private MobileAfterContactService requireMobileAfterContact() {
    if (mobileAfterContact == null) {
      throw new IllegalStateException("MobileAfterContactService is not wired into TwilioTelephonyAdapter (BE-359)");
    }
    return mobileAfterContact;
  }

  private RingFirstService requireRingFirst() {
    if (ringFirst == null) {
      throw new IllegalStateException("RingFirstService is not wired into TwilioTelephonyAdapter (BE-356)");
    }
    return ringFirst;
  }

  /**
   * BE-416: settles the campaign record of a dialer call that is aborted because the agent has no dial target. REQUIRED
   * ({@code @Lazy} setter: the handler itself needs this adapter); {@link #requireCampaignCallRelease()} fails loudly
   * when it is missing, so a campaign record is never left DIALING by a silent miswiring.
   */
  private com.contactcenter.domain.campaign.DialerCallbackHandler campaignCallRelease;

  @Lazy
  @Autowired
  public void setCampaignCallRelease(com.contactcenter.domain.campaign.DialerCallbackHandler campaignCallRelease) {
    this.campaignCallRelease = java.util.Objects.requireNonNull(campaignCallRelease, "campaignCallRelease");
  }

  private com.contactcenter.domain.campaign.DialerCallbackHandler requireCampaignCallRelease() {
    if (campaignCallRelease == null) {
      throw new IllegalStateException("DialerCallbackHandler is not wired into TwilioTelephonyAdapter (BE-416)");
    }
    return campaignCallRelease;
  }

  private RingFirstProperties ringFirstProperties = new RingFirstProperties();

  @Autowired(required = false)
  public void setRingFirstProperties(RingFirstProperties ringFirstProperties) {
    this.ringFirstProperties = ringFirstProperties;
  }

  private void repairStaleVoiceEndpoint(String callId, UUID tenantId, UUID agentId) {
    if (agentVoiceEndpointService == null) {
      return;
    }
    try {
      agentVoiceEndpointService.get(tenantId, agentId);
    } catch (Exception e) {
      log.warn("[TwilioAdapter] Naprawa kanału głosowego po braku celu nie powiodła się: callId={}, agentId={}, "
          + "error={}", callId, agentId, TwilioErrors.describe(e));
    }
  }

  /** Address of the agent's current channel, EMPTY = no dial target (see {@link AgentVoiceAddressResolver}). */
  private Optional<AgentVoiceAddress> resolveAgentAddress(UUID tenantId, UUID agentId) {
    if (voiceAddressResolver == null) {
      throw new IllegalStateException("AgentVoiceAddressResolver is not wired into TwilioTelephonyAdapter");
    }
    return voiceAddressResolver.resolve(tenantId, agentId);
  }

  @Lazy
  @Autowired
  public void setContactService(ContactService contactService) {
    this.contactService = contactService;
  }

  /**
   * Bazowy URL aplikacji (np. https://example.com) – wymagany do budowania TwiML
   * dla transferu do kolejki (URL callbacków konferencji i muzyki oczekiwania).
   */
  @Value("${app.base-url:http://localhost:8080}")
  private String appBaseUrl;

  /**
   * Cache per-tenant TwilioRestClient (max 100, TTL 15 min).
   * Inicjowany w {@link #init()} – nie jest final, żeby można było wywołać init() w testach.
   */
  private Cache<UUID, TwilioRestClient> clientCache;

  private CacheInvalidationBus cacheInvalidationBus;

  /**
   * Współdzielony klient HTTP do wywołań REST Twilio (konfiguracja numerów).
   * Inicjowany w {@link #init()} – jeden egzemplarz na cały czas życia beana, aby uniknąć
   * wycieku puli wątków przy wywoływaniu {@code setStatusCallbackEvents} per tenant.
   */
  private java.net.http.HttpClient httpClient;

  // =========================================================================
  // Inicjalizacja
  // =========================================================================

  /**
   * Inicjalizuje Twilio SDK przy starcie beana.
   * Weryfikuje obecność wymaganych konfiguracji przed inicjalizacją.
   *
   * @throws IllegalStateException gdy accountSid lub authToken jest pusty
   */
  @PostConstruct
  public void init() {
    if (!StringUtils.hasText(twilioProperties.getAccountSid())) {
      throw new IllegalStateException(
          "[TwilioAdapter] twilio.account-sid jest wymagany gdy twilio.enabled=true");
    }
    if (!StringUtils.hasText(twilioProperties.getAuthToken())) {
      throw new IllegalStateException(
          "[TwilioAdapter] twilio.auth-token jest wymagany gdy twilio.enabled=true");
    }

    clientCache = Caffeine.newBuilder()
            .maximumSize(100)
            .expireAfterWrite(15, TimeUnit.MINUTES)
            .build();

    httpClient = java.net.http.HttpClient.newHttpClient();

    if (cacheInvalidationBus != null) {
      cacheInvalidationBus.subscribe(CacheInvalidationChannel.TWILIO_CLIENT, this::invalidateClient);
    } else {
      log.warn("[TwilioAdapter] Brak CacheInvalidationBus - unieważnianie cache klientów Twilio między "
          + "instancjami wyłączone, zmiana konfiguracji dotrze do innych instancji dopiero po TTL (15 min).");
    }

    log.info("[TwilioAdapter] Zainicjalizowany z per-tenant TwilioRestClient cache (max=100, ttl=15min). " +
             "accountSid={}..., phoneNumber={}",
        maskSid(twilioProperties.getAccountSid()),
        PhoneMasking.mask(twilioProperties.getPhoneNumber()));

    configureStatusCallbacksForAllTenants();
  }

  /**
   * Setter injection z {@code @Lazy} rozwiązuje circular dependency:
   * TwilioTelephonyAdapter → UserService → ContactService → TelephonyAdapter → TwilioTelephonyAdapter.
   */
  @Lazy
  @Autowired
  public void setUserService(UserService userService) {
    this.userService = userService;
  }

  /**
   * Konfiguruje StatusCallback URL i StatusCallbackEvent dla wszystkich numerów Twilio
   * przypisanych do aktywnych tenantów w bazie danych.
   *
   * <p>Wywoływana przy starcie beana, po inicjalizacji SDK. Operacja jest idempotentna –
   * wielokrotne uruchomienie nadpisuje te same wartości w Twilio bez skutków ubocznych.
   *
   * <p>Błąd konfiguracji dla pojedynczego numeru jest logowany jako WARN i nie przerywa
   * przetwarzania pozostałych numerów. Błąd krytyczny (np. utrata połączenia z Twilio API)
   * jest logowany jako ERROR, ale nie blokuje startu aplikacji.
   *
   * <p>Metoda pobiera tenantów cross-tenant (bez filtrowania RLS), ponieważ operuje
   * w kontekście startu aplikacji, a nie w kontekście konkretnego tenanta.
   */
  private void configureStatusCallbacksForAllTenants() {
    if (!twilioProperties.isEnabled()) {
      return;
    }

    log.info("[TwilioAdapter] Rozpoczynam konfigurację StatusCallback dla wszystkich aktywnych tenantów...");

    try {
      List<Tenant> activeTenants = tenantService.getActiveTenants();

      if (activeTenants.isEmpty()) {
        log.info("[TwilioAdapter] Brak aktywnych tenantów – pomijam konfigurację StatusCallback.");
        return;
      }

      int configured = 0;
      int skipped = 0;

      for (Tenant tenant : activeTenants) {
        String phoneNumber = tenant.getTwilioPhoneNumber();
        if (!StringUtils.hasText(phoneNumber)) {
          log.debug("[TwilioAdapter] Tenant {} nie ma skonfigurowanego numeru Twilio – pomijam.",
              tenant.getId());
          skipped++;
          continue;
        }

        TenantContext.setTenantId(tenant.getId());
        try {
          String callbackUrl = buildStatusCallbackUrl(tenant.getId());
          if (!StringUtils.hasText(callbackUrl)) {
            log.warn("[TwilioAdapter] Brak StatusCallback URL dla tenanta {} (numer: {}) – pomijam.",
                tenant.getId(), PhoneMasking.mask(phoneNumber));
            skipped++;
            continue;
          }

          // Wyszukaj numer w koncie Twilio po numerze E.164
          TwilioRestClient tenantClient = resolveRestClient(tenant.getId());
          var phoneNumbers = IncomingPhoneNumber.reader()
              .setPhoneNumber(new PhoneNumber(phoneNumber))
              .read(tenantClient);

          if (phoneNumbers == null || !phoneNumbers.iterator().hasNext()) {
            log.warn("[TwilioAdapter] Numer {} (tenant {}) nie znaleziony w koncie Twilio – pomijam.",
                PhoneMasking.mask(phoneNumber), tenant.getId());
            skipped++;
            continue;
          }

          IncomingPhoneNumber found = phoneNumbers.iterator().next();
          String sid = found.getSid();

          // Twilio Java SDK (10.x) nie obsługuje StatusCallbackEvent na IncomingPhoneNumberUpdater.
          // Ustawiamy URL przez SDK, a eventy przez bezpośrednie wywołanie REST API (Java HttpClient).
          IncomingPhoneNumber.updater(sid)
              .setStatusCallback(URI.create(callbackUrl))
              .setStatusCallbackMethod(com.twilio.http.HttpMethod.POST)
              .update(tenantClient);

          setStatusCallbackEvents(sid, callbackUrl, tenant.getId());

          log.info("[TwilioAdapter] Skonfigurowano StatusCallback + StatusCallbackEvents dla numeru {}, tenant {}",
              PhoneMasking.mask(phoneNumber), tenant.getId());
          configured++;

        } catch (ApiException e) {
          log.warn("[TwilioAdapter] Błąd Twilio API dla numeru {} (tenant {}): code={}, message={} – kontynuuję.",
              PhoneMasking.mask(phoneNumber), tenant.getId(), e.getCode(), TwilioErrors.describe(e));
        } catch (Exception e) {
          log.warn("[TwilioAdapter] Nieoczekiwany błąd dla numeru {} (tenant {}): {} – kontynuuję.",
              PhoneMasking.mask(phoneNumber), tenant.getId(), TwilioErrors.describe(e));
        } finally {
          TenantContext.clear();
        }
      }

      log.info("[TwilioAdapter] Konfiguracja StatusCallback zakończona: skonfigurowano={}, pominięto={}",
          configured, skipped);

    } catch (Exception e) {
      log.error("[TwilioAdapter] Krytyczny błąd podczas konfiguracji StatusCallback – start aplikacji kontynuowany: {}",
          TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  // =========================================================================
  // TelephonyAdapter implementation
  // =========================================================================

  /**
   * {@inheritDoc}
   *
   * <p>Inicjuje wychodzące połączenie przez Twilio REST API.
   * Numer {@code from} jest zastępowany przez numer Twilio z konfiguracji
   * ({@code twilio.phone-number}) – Twilio wymaga numeru zweryfikowanego w konsoli.
   * Przekazany parametr {@code from} jest logowany, ale ignorowany w wywołaniu API.
   *
   * <p>Odpowiedź TwiML pod {@code statusCallbackUrl} definiuje zachowanie po odebraniu.
   *
   * <p>Kontrakt wyjątków (BE-238, R1): {@link TelephonyException} = Twilio ODRZUCIŁO żądanie ({@code ApiException}) -
   * połączenie na pewno nie powstało. Inny {@link RuntimeException} (np. {@code ApiConnectionException}, timeout SDK)
   * oznacza WYNIK NIEZNANY - żądanie mogło dotrzeć do Twilio, więc wołający nie może ponawiać połączenia od razu.
   * Po udanym {@code create()} adapter już nie rzuca (Redis / RabbitMQ / mapowanie statusu: tylko WARN).
   *
   * @throws TelephonyException gdy Twilio API zwróci błąd lub brak numeru telefonu w konfiguracji
   */
  @Override
  public CallSession initiateCall(UUID tenantId, String from, String to, UUID agentId, UUID campaignId, UUID callbackId) {
    return placeCall(tenantId, from, to, agentId, campaignId, callbackId, null);
  }

  /** {@inheritDoc} */
  @Override
  public CallSession initiateCallForContact(UUID tenantId, String from, String to, UUID agentId, UUID contactId) {
    return placeCall(tenantId, from, to, agentId, null, null, Objects.requireNonNull(contactId, "contactId"));
  }

  private CallSession placeCall(UUID tenantId, String from, String to, UUID agentId, UUID campaignId, UUID callbackId,
                                UUID existingContactId) {
    log.info("[TwilioAdapter] Inicjuję połączenie wychodzące: tenantId={}, from={}, to={}, agentId={}, campaignId={}, callbackId={}",
        tenantId, PhoneMasking.mask(from), PhoneMasking.mask(to), agentId, campaignId, callbackId);

    // contactId wyciągnięte poza try – potrzebne w catch do oznaczenia Contact jako ERROR
    // gdy Twilio API rzuci ApiException po tym jak rekord kontaktu już istnieje w DB.
    UUID contactId = null;

    try {
      String twilioFrom = resolvePhoneNumber(tenantId);

      // contactId jest generowany PRZED wywołaniem Twilio API, żeby nazwa konferencji
      // była identyczna z tą używaną przez dialAgentIntoConference() ("contact-{contactId}").
      // Bez tej spójności klient ląduje w innej konferencji niż agent → brak audio.
      //
      // Kolejność: generate contactId → build TwiML z "contact-{contactId}" → Twilio API
      // (uzyskujemy callSid) → persistOutboundContact() z gotowym callSid i pre-wygenerowanym contactId.
      // Dzięki temu:
      // 1. sip_call_id jest ustawiony atomowo podczas INSERT (brak stanu "null callSid").
      // 2. handleWebhookStatusUpdate() zawsze znajdzie contact po callSid → nie tworzy
      //    duplikatu INBOUND nawet gdy webhook dotrze przed powrotem z creator.create().
      // 3. Wyścig eliminowany: direction=outbound-api z Twilio + sesja Redis zabezpieczają
      //    przed INBOUND niezależnie od czasu dostarczenia pierwszego StatusCallback.
      contactId = existingContactId != null ? existingContactId : java.util.UUID.randomUUID();
      String tempConferenceName = "contact-" + contactId;

      String rawBase = buildRawWebhookBaseUrl(tenantId);
      StringBuilder conferenceAttrs = new StringBuilder();
      // endConferenceOnExit="true" – klient rozłączając się (lub po rozłączeniu przez hangupCall)
      // kończy konferencję, co wyzwala callbacki /conference i /recording po stronie Twilio.
      // Bez tego atrybutu konferencja trwałaby do czasu wyjścia ostatniego uczestnika.
      conferenceAttrs.append("startConferenceOnEnter=\"false\" endConferenceOnExit=\"true\"");
      if (rawBase != null) {
        // URL callbacku konferencji — konferencja nosi nazwę "contact-{contactId}" (już wygenerowane wyżej).
        String confStatusCallbackUrl = rawBase + "/conference?tenantId=" + tenantId;
        conferenceAttrs.append(" statusCallback=\"").append(confStatusCallbackUrl).append("\"");
        conferenceAttrs.append(" statusCallbackEvent=\"end\"");
        conferenceAttrs.append(" statusCallbackMethod=\"POST\"");
      }

      String outboundTwiml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
          + "<Response><Dial>"
          + "<Conference " + conferenceAttrs + ">"
          + tempConferenceName
          + "</Conference>"
          + "</Dial></Response>";

      var creator = Call.creator(
          new PhoneNumber(to),
          new PhoneNumber(twilioFrom),
          new Twiml(outboundTwiml)
      );

      if (rawBase != null) {
        // BE-360: a pre-inserted contact is named in the URL, so that the first callback can write the CallSid on it
        // even if this instance dies before doing so (see OccupiedSlot#ORPHANED_DIAL_RESERVATION_SQL)
        creator.setStatusCallback(URI.create(rawBase + "?tenantId=" + tenantId
            + (existingContactId != null ? "&contactId=" + existingContactId : "")));
        creator.setStatusCallbackMethod(com.twilio.http.HttpMethod.POST);
        // Dozwolone eventy dla outbound calls: initiated, ringing, answered, completed.
        // "canceled" jest niedozwolony dla połączeń wychodzących (Twilio error 21626) –
        // obowiązuje wyłącznie dla inbound (klient rozłącza się w kolejce → ABANDONED).
        creator.setStatusCallbackEvent(java.util.List.of(
            "initiated", "ringing", "answered", "completed"));
      }

      TwilioRestClient restClient = resolveRestClient(tenantId);
      Instant createStartedAt = Instant.now();
      Call call;
      boolean adopted = false;
      try {
        call = creator.create(restClient);
      }
      catch (ApiException e) {
        // BE-311: the SDK reports a network failure (timeout, reset) as an ApiException without code / status.
        // That is NOT a rejection by Twilio: treat it as a lost create() response (unknown outcome, no redial).
        if (!TwilioErrors.isNetworkError(e)) {
          throw e;
        }
        call = recoverCallAfterLostCreate(tenantId, to, twilioFrom, createStartedAt,
            new ApiConnectionException(e.getMessage(), e));
        adopted = true;
      }
      catch (ApiConnectionException e) {
        // BE-232: the response was lost (timeout / connection reset) - Twilio may have created the call. Recover it
        // by lookup instead of failing: failing makes the caller redial = a second call to the customer.
        call = recoverCallAfterLostCreate(tenantId, to, twilioFrom, createStartedAt, e);
        adopted = true;
      }
      String callSid = call.getSid();

      // Utwórz rekord Contact PO uzyskaniu callSid z Twilio API, żeby sip_call_id
      // był dostępny atomowo od razu w INSERT. Eliminuje to okno czasowe gdy
      // StatusCallback mógłby dotrzeć zanim backfill uzupełni callSid w DB.
      // contactId zostało wygenerowane wcześniej i użyte jako nazwa konferencji w TwiML —
      // persistOutboundContact() używa tego samego UUID, zapewniając spójność z dialAgentIntoConference().
      UUID persistResult = existingContactId != null
          ? linkCallSid(existingContactId, callSid, tenantId)
          : persistOutboundContact(tenantId, from, to, agentId, campaignId, callbackId, callSid, contactId);
      if (persistResult == null) {
        // Nadpisz tylko gdy persist się nie powiódł (null oznacza błąd DB), żeby zmienna
        // contactId w catch była null — analogicznie jak dotychczas.
        contactId = null;
      }

      // BE-238 (R1): od tego miejsca połączenie ISTNIEJE w Twilio. Żaden skutek uboczny poniżej (log, mapowanie statusu,
      // Redis, RabbitMQ) nie może rzucić - wyjątek po create() sprawiłby, że wołający uzna połączenie za niepowstałe
      // i ponowi je (drugie połączenie do klienta). Błąd = WARN (bez numerów) i zwrot sesji z callSid.
      CallSession session = buildSessionAfterCreate(call, callSid, tenantId, agentId, from, to, contactId);
      if (adopted) {
        session = mergeWithWebhookSession(session);
      }

      try {
        saveSession(session);
      }
      catch (RuntimeException e) {
        log.warn("[TwilioAdapter] Połączenie {} utworzone, ale zapis sesji w Redis nie powiódł się: {}",
            callSid, TwilioErrors.describe(e));
      }

      // Publikuj CALL_OUTBOUND (nie CALL_INCOMING) – frontend odróżnia kierunek po typie eventu
      try {
        eventPublisher.publishOutbound(callSid, contactId, tenantId, agentId, from, to);
      }
      catch (RuntimeException e) {
        log.warn("[TwilioAdapter] Połączenie {} utworzone, ale publikacja CALL_OUTBOUND nie powiodła się: {}",
            callSid, TwilioErrors.describe(e));
      }

      return session;

    }
    catch (ApiException e) {
      // neither the message nor the stack trace: Twilio puts the dialled number in them
      log.error("[TwilioAdapter] Błąd Twilio API przy initiateCall: to={}, code={}, status={}, type={}, contactId={}",
          PhoneMasking.mask(to), e.getCode(), e.getStatusCode(), e.getClass().getSimpleName(), contactId);
      // Jeśli rekord Contact został już zapisany (contactId != null), oznacz go jako ERROR,
      // aby nie pozostał na zawsze w statusie QUEUED (co fałszuje metryki kolejki).
      if (contactId != null) {
        try {
          contactService.updateContactStatusOnTelephonyEvent(contactId, tenantId, "ERROR", null);
          log.info("[TwilioAdapter] Kontakt {} oznaczony jako ERROR po błędzie Twilio API (code={})",
              contactId, e.getCode());
        } catch (Exception updateEx) {
          log.warn("[TwilioAdapter] Nie udało się zaktualizować statusu kontaktu {} na ERROR: {}",
              contactId, TwilioErrors.describe(updateEx));
        }
      }
      throw new TelephonyException(contactId != null ? contactId.toString() : null,
          "Nie można zainicjować połączenia przez Twilio: " + TwilioErrors.describe(e), e);
    }
  }

  /** BE-360: the pre-inserted contact gets the CallSid. Never throws: the call already exists (BE-238 R1). */
  private UUID linkCallSid(UUID contactId, String callSid, UUID tenantId) {
    try {
      contactService.backfillCallSidInMetadata(contactId, callSid, tenantId);
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się zapisać callSid na kontakcie: contactId={}, callSid={}, error={}",
          contactId, callSid, TwilioErrors.describe(e));
    }
    return contactId;
  }

  /**
   * BE-360: a status callback named the contact reserved for this call. Writes the CallSid only when the contact has
   * none yet (tenant-scoped, idempotent).
   */
  public void linkReservedContact(String callSid, UUID tenantId, UUID contactId) {
    linkCallSid(contactId, callSid, tenantId);
  }

  private static String agentFailureHangupKey(UUID tenantId, UUID contactId) {
    return AGENT_FAILURE_HANGUP_PREFIX + tenantId + ":" + contactId;
  }

  /** BE-360: whether this caller is the first to report the failed agent leg; a Redis failure counts as first. */
  private boolean claimAgentFailureHangup(UUID tenantId, UUID contactId) {
    try {
      return !Boolean.FALSE.equals(stringRedisTemplate.opsForValue()
          .setIfAbsent(agentFailureHangupKey(tenantId, contactId), "1", AGENT_FAILURE_HANGUP_TTL));
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się zapisać znacznika CALL_HANGUP: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
      return true;
    }
  }

  /**
   * BE-360: CALL_HANGUP {@code agent-leg-failed} already went out or is still owed - the customer leg's events report
   * nothing for this contact.
   */
  private boolean agentFailureReported(UUID tenantId, UUID contactId) {
    if (tenantId == null || contactId == null) {
      return false;
    }
    try {
      return Boolean.TRUE.equals(stringRedisTemplate.hasKey(agentFailureHangupKey(tenantId, contactId)))
          || Boolean.TRUE.equals(pendingAbort(tenantId, contactId));
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się odczytać znacznika CALL_HANGUP: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
      return false;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void abortOutboundCall(UUID tenantId, UUID contactId, boolean agentFailed) {
    CallSession session = requireSession(contactId.toString());
    if (!tenantId.equals(session.getTenantId()) || !"OUTBOUND".equals(session.getDirection())) {
      return;
    }
    boolean ended = session.getStatus() == CallSession.CallStatus.ENDED || session.getEndedAt() != null;
    Boolean pending = null;
    try {
      pending = readPendingAbort(tenantId, contactId);
    } catch (RuntimeException e) {
      if (ended) {
        throw e; // unknown is not "nothing pending": the caller keeps the watch and retries
      }
      log.warn("[TwilioAdapter] Nie udało się odczytać znacznika przerywania: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
    }
    // an ended session is left alone, unless an earlier attempt to give this call up did not finish
    if (ended && pending == null) {
      return;
    }
    // once a failed leg, always a failed leg: a later retry of the earlier "agent left" does not downgrade it
    boolean failed = agentFailed || Boolean.TRUE.equals(pending);
    if (!failed && session.getClientAnsweredAt() != null) {
      return; // the conference ends with the agent leg
    }
    // before any effect: until it is cleared, a retry runs again (and, after a failed leg, the customer's events
    // report nothing)
    boolean marked = markAbortPending(tenantId, contactId, failed);
    // ENDED first: a repeat (ring-first and the request thread may both get here) is a no-op, and the customer's
    // "completed" callback does not classify the call again
    try {
      Instant abortedAt = Instant.now();
      updateSession(session.getCallId(), session,
          current -> current.withStatus(CallSession.CallStatus.ENDED).withEndedAt(abortedAt));
    } catch (RuntimeException e) {
      // never a reason to leave the customer on the line
      log.warn("[TwilioAdapter] Nie udało się zapisać sesji po przerwaniu połączenia: callId={}, error={}",
          session.getCallId(), TwilioErrors.describe(e));
    }
    log.warn("[TwilioAdapter] Przerywam połączenie wychodzące (noga agenta): callId={}, contactId={}, "
        + "agentFailed={}", session.getCallId(), contactId, failed);
    try {
      contactService.updateContactStatusIfNotTerminal(
          contactId, tenantId, failed ? "ERROR" : "NOT_REACHED", Instant.now());
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się zamknąć kontaktu po przerwaniu połączenia: contactId={}, error={}",
          contactId, TwilioErrors.describe(e));
    }
    try {
      contactEventService.closeAgent(contactId, tenantId);
      contactEventService.closeHold(contactId, tenantId);
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się zamknąć etapów kontaktu: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
    }
    if (failed) {
      releaseCampaignRecord(session);
    }
    try {
      completeCustomerLegOfAbort(session);
      if (failed) {
        publishAgentFailure(session, contactId, tenantId);
      }
    } catch (RuntimeException e) {
      // With the marker stored, the retry runs on an ENDED session, and writing the old snapshot back could only
      // overwrite what a webhook has stored meanwhile. Without it, the live session is all a retry can go by.
      if (!marked) {
        try {
          saveSession(session);
        } catch (RuntimeException saveError) {
          log.warn("[TwilioAdapter] Nie udało się przywrócić sesji: callId={}, error={}", session.getCallId(),
              TwilioErrors.describe(saveError));
        }
      }
      throw e;
    }
    clearAbortPending(tenantId, contactId);
  }

  /** {@inheritDoc} */
  @Override
  public void retryPendingAbort(UUID tenantId, UUID contactId) {
    Boolean agentFailed = readPendingAbort(tenantId, contactId); // throws = the caller keeps the watch
    if (agentFailed != null) {
      abortOutboundCall(tenantId, contactId, agentFailed);
    }
  }

  /** One short attempt (the callers run on scheduler and webhook threads); a finished call counts as done. */
  private void completeCustomerLegOfAbort(CallSession session) {
    try {
      Call.updater(session.getCallId())
          .setStatus(Call.UpdateStatus.COMPLETED)
          .update(resolveLiveCallClient(session.getTenantId()));
    } catch (ApiException e) {
      if (!TwilioErrors.isNotFound(e) && !Integer.valueOf(CALL_NOT_IN_PROGRESS_CODE).equals(e.getCode())) {
        throw e;
      }
      log.debug("[TwilioAdapter] Połączenie {} już zakończone ({})", session.getCallId(), e.getCode());
    }
  }

  /**
   * The customer's call is over while the abort of a failed leg is still unfinished: nothing is left to ask Twilio
   * for, so the owed CALL_HANGUP goes out now (the agent's tab must not wait for the next retry).
   */
  private void finishAbortOfEndedCustomerCall(CallSession session) {
    UUID tenantId = session.getTenantId();
    UUID contactId = session.getContactId();
    if (tenantId == null || !Boolean.TRUE.equals(pendingAbort(tenantId, contactId))) {
      return;
    }
    try {
      if (publishAgentFailure(session, contactId, tenantId)) {
        clearAbortPending(tenantId, contactId);
      }
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się opublikować CALL_HANGUP (ponowi rekoncyliacja): contactId={}, "
          + "error={}", contactId, TwilioErrors.describe(e));
      requireRingFirst().watchAbortRetry(tenantId, contactId);
    }
  }

  /**
   * At most one event per contact; a failed publication releases the claim, so that a retry can send it.
   *
   * @return whether this call published it
   */
  private boolean publishAgentFailure(CallSession session, UUID contactId, UUID tenantId) {
    if (!claimAgentFailureHangup(tenantId, contactId)) {
      return false;
    }
    try {
      eventPublisher.publishHangup(session.getCallId(), contactId, tenantId, session.getAgentId(), session.getFrom(),
          session.getTo(), OUTCOME_AGENT_LEG_FAILED);
      return true;
    } catch (RuntimeException e) {
      try {
        stringRedisTemplate.delete(agentFailureHangupKey(tenantId, contactId));
      } catch (RuntimeException deleteError) {
        log.warn("[TwilioAdapter] Nie udało się zwolnić znacznika CALL_HANGUP: contactId={}, error={}", contactId,
            TwilioErrors.describe(deleteError));
      }
      throw e;
    }
  }

  private static String abortPendingKey(UUID tenantId, UUID contactId) {
    return ABORT_PENDING_PREFIX + tenantId + ":" + contactId;
  }

  /**
   * The TTL is set once and never renewed: it bounds the retries. A failed leg overwrites an earlier "agent left"
   * marker (keeping that TTL), never the other way round.
   *
   * @return whether the marker is stored
   */
  private boolean markAbortPending(UUID tenantId, UUID contactId, boolean agentFailed) {
    String key = abortPendingKey(tenantId, contactId);
    try {
      if (agentFailed) {
        stringRedisTemplate.execute(MARK_ABORT_FAILED_SCRIPT, List.of(key), ABORT_AGENT_FAILED,
            Long.toString(ringFirstProperties.getAttemptTtl().toMillis()));
      } else {
        stringRedisTemplate.opsForValue().setIfAbsent(key, ABORT_AGENT_LEFT, ringFirstProperties.getAttemptTtl());
      }
      return true;
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się zapisać znacznika przerywania: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
      return false;
    }
  }

  /** @return whether the unfinished abort was for a failed agent leg; {@code null} = none unfinished */
  private Boolean readPendingAbort(UUID tenantId, UUID contactId) {
    String value = stringRedisTemplate.opsForValue().get(abortPendingKey(tenantId, contactId));
    return value == null ? null : ABORT_AGENT_FAILED.equals(value);
  }

  /** {@link #readPendingAbort} for the event paths, where an unreadable marker counts as none. */
  private Boolean pendingAbort(UUID tenantId, UUID contactId) {
    try {
      return readPendingAbort(tenantId, contactId);
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się odczytać znacznika przerywania: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
      return null;
    }
  }

  private void clearAbortPending(UUID tenantId, UUID contactId) {
    try {
      stringRedisTemplate.delete(abortPendingKey(tenantId, contactId));
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się usunąć znacznika przerywania: contactId={}, error={}", contactId,
          TwilioErrors.describe(e));
    }
  }

  private void releaseCampaignRecord(CallSession session) {
    try {
      boolean campaignCall = requireCampaignCallRelease().releaseCallAbortedWithoutAgentTarget(session.getCallId());
      if (campaignCall) {
        log.info("[TwilioAdapter] Rekord kampanii wrócił do ponowienia bez zużycia próby: callId={}",
            session.getCallId());
      }
    } catch (RuntimeException e) {
      // the record stays DIALING: OrphanedDialingReaper releases it (and counts the attempt) - never fatal here
      log.error("[TwilioAdapter] Nie udało się zwolnić rekordu kampanii po przerwaniu połączenia: callId={}, "
          + "error={}", session.getCallId(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  private void endCustomerLeg(CallSession session) {
    try {
      completeCallRetryingOnNetworkError(session.getCallId(), session.getTenantId());
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Nie udało się zakończyć połączenia klienta: callId={}, error={}",
          session.getCallId(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  /** One page, newest call first: the call we look for was created moments ago. */
  private static final long LOOKUP_PAGE_SIZE = 10;

  /**
   * BE-232: connect / read timeout of the lookup request (does not change the global client used by create()). The
   * total extra time after a lost create() is therefore bounded by about connect + read (default 3 s + 4 s).
   */
  @Value("${twilio.lookup.connect-timeout-ms:3000}")
  private int lookupConnectTimeoutMs = 3000;
  @Value("${twilio.lookup.read-timeout-ms:4000}")
  private int lookupReadTimeoutMs = 4000;
  /** Shared (one connection pool) HTTP client with the short lookup timeouts; created lazily. */
  private volatile com.twilio.http.HttpClient lookupHttpClient;

  /**
   * BE-232: optional (setter) so that a context without metrics still works; same pattern as
   * {@link #setCacheInvalidationBus} (the class is built with a positional {@code @RequiredArgsConstructor} that many
   * tests call directly).
   */
  private LockSkipMetrics lockSkipMetrics;

  @Autowired(required = false)
  public void setLockSkipMetrics(LockSkipMetrics lockSkipMetrics) {
    this.lockSkipMetrics = lockSkipMetrics;
  }

  /**
   * BE-232 - idempotency of {@code initiateCall} after a lost response. Twilio's Calls.create has no idempotency key and
   * the Call resource carries no field we control, so there is NO deterministic correlation (the conference
   * {@code contact-<contactId>} only exists after the customer answers); the match is a tightened heuristic:
   * a call to the same {@code To} from the same {@code From}, created at most {@link #LOOKUP_CLOCK_SKEW_SECONDS} s
   * before the attempt, whose SID is not yet linked to any contact. EXACTLY one such call is adopted (the caller
   * continues as after a normal response, no redial); none or more than one (ambiguous) = state unknown: the original
   * exception is rethrown and callers apply "unknown outcome = never redial" (BE-238/BE-266), counted as
   * {@code dialer.call_state_lost{source=adapter}}. One list request with a short timeout, only on this uncertain path.
   */
  private Call recoverCallAfterLostCreate(UUID tenantId, String to, String from, Instant attemptStart,
                                          ApiConnectionException lostResponse) {
    LookupOutcome outcome = null;
    try {
      outcome = lookupRecentCalls(resolveLookupClient(tenantId), tenantId, to, from, attemptStart);
    }
    catch (RuntimeException lookupFailure) {
      lostResponse.addSuppressed(lookupFailure);
      log.warn("[TwilioAdapter] Odpowiedź create() utracona, a sprawdzenie stanu w Twilio też się nie powiodło "
          + "(tenant={}): {}", tenantId, lookupFailure.getClass().getSimpleName());
    }
    CallLookup result = outcome == null ? CallLookup.UNKNOWN : outcome.result();
    recordLookup(LockSkipMetrics.SOURCE_ADAPTER, result);
    if (outcome != null && outcome.adoptable() != null) {
      log.warn("[TwilioAdapter] Odpowiedź create() utracona ({}), ale połączenie {} istnieje w Twilio - przejmuję je "
          + "(bez ponownego wybierania), tenant={}", lostResponse.getClass().getSimpleName(),
          outcome.adoptable().getSid(), tenantId);
      return outcome.adoptable();
    }
    if (lockSkipMetrics != null) {
      lockSkipMetrics.recordCallStateLost(LockSkipMetrics.SOURCE_ADAPTER);
    }
    log.warn("[TwilioAdapter] Odpowiedź create() utracona, stan połączenia nieustalony (lookup={}, kandydatów={}) - "
        + "wynik NIEZNANY, wołający nie może ponawiać, tenant={}", result,
        outcome == null ? "n/a" : outcome.candidates(), tenantId);
    // BE-469: callers log this one with its stack trace
    throw TwilioErrors.scrub(lostResponse);
  }

  /**
   * After an adopted call a webhook may already have stored a minimal session (contactId = null, newer status): its
   * status / timestamps win over the freshly built session, so the adoption never rewinds an answered or ended call.
   */
  private CallSession mergeWithWebhookSession(CallSession fresh) {
    try {
      CallSession fromWebhook = loadSessionFromRedis(fresh.getCallId());
      if (fromWebhook == null) {
        return fresh;
      }
      return fresh.withStatus(fromWebhook.getStatus())
          .withAnsweredAt(fromWebhook.getAnsweredAt())
          .withClientAnsweredAt(fromWebhook.getClientAnsweredAt())
          .withEndedAt(fromWebhook.getEndedAt());
    }
    catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się uzgodnić sesji z webhookiem dla przejętego połączenia {}: {}",
          fresh.getCallId(), TwilioErrors.describe(e));
      return fresh;
    }
  }

  private void recordLookup(String source, CallLookup result) {
    if (lockSkipMetrics != null) {
      lockSkipMetrics.recordCallLookup(source, result.name());
    }
  }

  /**
   * @param result     FOUND when at least one unlinked candidate exists (a call exists), NOT_FOUND when none
   * @param adoptable  the call to adopt: only when there is EXACTLY one candidate, otherwise {@code null}
   * @param candidates number of unlinked candidates
   */
  private record LookupOutcome(CallLookup result, Call adoptable, int candidates) { }

  /**
   * One list request (newest first): calls to {@code to} (and {@code from} when given) created at/after
   * {@code since - LOOKUP_CLOCK_SKEW_SECONDS}, minus those whose SID is already linked to a contact of the tenant.
   * Throws on any provider / DB error (callers map it to UNKNOWN).
   */
  private LookupOutcome lookupRecentCalls(TwilioRestClient client, UUID tenantId, String to, String from, Instant since) {
    var reader = Call.reader().setTo(new PhoneNumber(to));
    if (StringUtils.hasText(from)) {
      reader = reader.setFrom(new PhoneNumber(from));
    }
    Instant lowerBound = since.minusSeconds(LOOKUP_CLOCK_SKEW_SECONDS);
    java.util.List<Call> candidates = new java.util.ArrayList<>();
    for (Call c : reader.setPageSize(LOOKUP_PAGE_SIZE).firstPage(client).getRecords()) {
      if (c.getDateCreated() != null && !c.getDateCreated().toInstant().isBefore(lowerBound)
          && contactService.findContactIdByCallSid(c.getSid(), tenantId).isEmpty()) {
        candidates.add(c);
      }
    }
    return new LookupOutcome(candidates.isEmpty() ? CallLookup.NOT_FOUND : CallLookup.FOUND,
        candidates.size() == 1 ? candidates.get(0) : null, candidates.size());
  }

  /** {@inheritDoc} - one Twilio list request with a short timeout; every failure is UNKNOWN (never throws). */
  @Override
  public CallLookup findOutboundCall(UUID tenantId, String to, Instant since) {
    try {
      return lookupRecentCalls(resolveLookupClient(tenantId), tenantId, to, null, since).result();
    }
    catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się sprawdzić istnienia połączenia w Twilio (tenant={}): {}", tenantId,
          e.getClass().getSimpleName());
      return CallLookup.UNKNOWN;
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>The SDK reports network failures as {@link ApiException} too, so "rejected" and "unknown" are told apart by
   * status and cause.
   */
  @Override
  public void redirectCall(UUID tenantId, String callSid, String twiml) {
    TwilioRestClient client = resolveLiveCallClient(tenantId);
    try {
      Call.updater(callSid).setTwiml(new Twiml(twiml)).update(client);
    }
    catch (RuntimeException e) {
      if (TwilioErrors.certainlyNotApplied(e)) {
        throw new TelephonyException(callSid, "Twilio nie przekierowało połączenia: " + TwilioErrors.describe(e), e);
      }
      throw new CallStateUnknownException(callSid,
          "Wynik przekierowania połączenia w Twilio nieznany: " + TwilioErrors.describe(e), e);
    }
    log.info("[TwilioAdapter] Połączenie przekierowane na nowy TwiML: callId={}, tenant={}", callSid, tenantId);
  }

  @Override
  public boolean isCallLive(UUID tenantId, String callSid) {
    try {
      Call.Status status = Call.fetcher(callSid).fetch(resolveLiveCallClient(tenantId)).getStatus();
      return status == Call.Status.QUEUED || status == Call.Status.RINGING || status == Call.Status.IN_PROGRESS;
    }
    catch (ApiException e) {
      if (Integer.valueOf(404).equals(e.getStatusCode())) {
        return false;
      }
      throw new TelephonyException(callSid, "Nie można odczytać stanu połączenia: " + TwilioErrors.describe(e), e);
    }
    catch (RuntimeException e) {
      throw new TelephonyException(callSid, "Nie można odczytać stanu połączenia: " + TwilioErrors.describe(e), e);
    }
  }

  @Override
  public boolean hasActiveConference(UUID tenantId, String conferenceName) {
    try {
      for (Conference conference : Conference.reader()
          .setFriendlyName(conferenceName)
          .setPageSize(LOOKUP_PAGE_SIZE)
          .firstPage(resolveLiveCallClient(tenantId))
          .getRecords()) {
        if (conference.getStatus() != Conference.Status.COMPLETED) {
          return true;
        }
      }
      return false;
    }
    catch (RuntimeException e) {
      throw new TelephonyException("Nie można sprawdzić konferencji " + conferenceName + ": " + TwilioErrors.describe(e));
    }
  }

  /**
   * Sets the call to COMPLETED. The update is idempotent, so a network failure (no answer at all) is retried once.
   * A second network failure is rethrown for the caller to classify.
   */
  private void completeCallRetryingOnNetworkError(String callSid, UUID tenantId) {
    try {
      Call.updater(callSid).setStatus(Call.UpdateStatus.COMPLETED).update(resolveRestClient(tenantId));
    }
    catch (ApiException | ApiConnectionException e) {
      // ApiConnectionException (SDK: no response at all) bypasses "catch ApiException" in callers
      if (e instanceof ApiException api && !TwilioErrors.isNetworkError(api)) {
        throw api;
      }
      log.warn("[TwilioAdapter] Błąd sieci przy rozłączaniu {} - ponawiam raz: {}", callSid, TwilioErrors.describe(e));
      Call.updater(callSid).setStatus(Call.UpdateStatus.COMPLETED).update(resolveRestClient(tenantId));
    }
  }

  /**
   * Operations on a live call that somebody is waiting for (a bot tool, whose response timeout must not be exceeded).
   * Timeouts of one attempt; the client makes no second one.
   */
  @Value("${twilio.live-call.connect-timeout-ms:2000}")
  private int liveCallConnectTimeoutMs = 2000;
  @Value("${twilio.live-call.read-timeout-ms:3000}")
  private int liveCallReadTimeoutMs = 3000;
  private volatile com.twilio.http.HttpClient liveCallHttpClient;

  private TwilioRestClient resolveLiveCallClient(UUID tenantId) {
    com.twilio.http.HttpClient http = liveCallHttpClient;
    if (http == null) {
      synchronized (this) {
        if (liveCallHttpClient == null) {
          liveCallHttpClient = new SingleAttemptHttpClient(
              org.apache.http.client.config.RequestConfig.custom()
                  .setConnectTimeout(liveCallConnectTimeoutMs)
                  .setConnectionRequestTimeout(liveCallConnectTimeoutMs)
                  .setSocketTimeout(liveCallReadTimeoutMs)
                  .build());
        }
        http = liveCallHttpClient;
      }
    }
    return tenantId == null ? buildGlobalClient(http) : buildClientForTenant(tenantId, http);
  }

  /**
   * BE-357: the request that creates an agent leg runs on the routing listener thread, so it gets short timeouts
   * ({@code telephony.ring-first.create-*-timeout}) and is sent ONCE (the SDK would repeat a 5xx POST and ring the phone
   * twice); a timeout is an unknown outcome handled by the coordinator. The reconciliation fetch has its own pair.
   */
  private volatile com.twilio.http.HttpClient agentLegCreateHttpClient;
  private volatile com.twilio.http.HttpClient agentLegFetchHttpClient;

  private TwilioRestClient resolveAgentLegCreateClient(UUID tenantId) {
    com.twilio.http.HttpClient http = agentLegCreateHttpClient;
    if (http == null) {
      synchronized (this) {
        if (agentLegCreateHttpClient == null) {
          agentLegCreateHttpClient = shortTimeoutSingleAttemptClient(ringFirstProperties.getCreateConnectTimeout(),
              ringFirstProperties.getCreateReadTimeout());
        }
        http = agentLegCreateHttpClient;
      }
    }
    return tenantId == null ? buildGlobalClient(http) : buildClientForTenant(tenantId, http);
  }

  private TwilioRestClient resolveAgentLegFetchClient(UUID tenantId) {
    com.twilio.http.HttpClient http = agentLegFetchHttpClient;
    if (http == null) {
      synchronized (this) {
        if (agentLegFetchHttpClient == null) {
          agentLegFetchHttpClient = shortTimeoutSingleAttemptClient(ringFirstProperties.getFetchConnectTimeout(),
              ringFirstProperties.getFetchReadTimeout());
        }
        http = agentLegFetchHttpClient;
      }
    }
    return tenantId == null ? buildGlobalClient(http) : buildClientForTenant(tenantId, http);
  }

  private static com.twilio.http.HttpClient shortTimeoutSingleAttemptClient(java.time.Duration connect,
                                                                            java.time.Duration read) {
    return new SingleAttemptHttpClient(org.apache.http.client.config.RequestConfig.custom()
        .setConnectTimeout((int) connect.toMillis())
        .setConnectionRequestTimeout((int) connect.toMillis())
        .setSocketTimeout((int) read.toMillis())
        .build());
  }

  /** Releases the shared lookup HTTP client (its connection pool); null-safe, never throws. */
  @PreDestroy
  void closeLookupHttpClient() {
    for (com.twilio.http.HttpClient http : new com.twilio.http.HttpClient[] {lookupHttpClient, liveCallHttpClient,
        agentLegCreateHttpClient, agentLegFetchHttpClient}) {
      if (http instanceof ClosableNetworkHttpClient closable) {
        closable.close();
      }
    }
    lookupHttpClient = null;
    liveCallHttpClient = null;
    agentLegCreateHttpClient = null;
    agentLegFetchHttpClient = null;
  }

  /** The SDK client exposes no close(); its protected {@code client} is the Apache pool we must release. */
  private static class ClosableNetworkHttpClient extends com.twilio.http.NetworkHttpClient {
    ClosableNetworkHttpClient(org.apache.http.client.config.RequestConfig config) {
      super(config);
    }

    void close() {
      if (client instanceof java.io.Closeable closeable) {
        try {
          closeable.close();
        }
        catch (java.io.IOException | RuntimeException e) {
          log.debug("[TwilioAdapter] Zamknięcie klienta lookupu: {}", TwilioErrors.describe(e));
        }
      }
    }
  }

  /** The SDK repeats 5xx answers up to three times, POST included; this client sends every request once. */
  static final class SingleAttemptHttpClient extends ClosableNetworkHttpClient {
    SingleAttemptHttpClient(org.apache.http.client.config.RequestConfig config) {
      super(config);
    }

    @Override
    public com.twilio.http.Response reliableRequest(com.twilio.http.Request request) {
      return makeRequest(request);
    }
  }

  /** Client for the lookup: the tenant's credentials, but the shared short-timeout HTTP client. */
  private TwilioRestClient resolveLookupClient(UUID tenantId) {
    com.twilio.http.HttpClient http = lookupHttpClient;
    if (http == null) {
      synchronized (this) {
        if (lookupHttpClient == null) {
          lookupHttpClient = new ClosableNetworkHttpClient(
              org.apache.http.client.config.RequestConfig.custom()
                  .setConnectTimeout(lookupConnectTimeoutMs)
                  .setConnectionRequestTimeout(lookupConnectTimeoutMs)
                  .setSocketTimeout(lookupReadTimeoutMs)
                  .build());
        }
        http = lookupHttpClient;
      }
    }
    return tenantId == null ? buildGlobalClient(http) : buildClientForTenant(tenantId, http);
  }

  /**
   * Builds the session of a call that Twilio has already accepted. Never throws: an unmappable status or a failing
   * log argument must not turn a placed call into an exception (BE-238, R1).
   */
  private CallSession buildSessionAfterCreate(Call call, String callSid, UUID tenantId, UUID agentId,
                                              String from, String to, UUID contactId) {
    CallSession.CallStatus status;
    try {
      log.info("[TwilioAdapter] Połączenie wychodzące zainicjowane: callSid={}, status={}, contactId={}",
          callSid, call.getStatus(), contactId);
      status = mapTwilioStatus(call.getStatus());
    }
    catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Połączenie {} utworzone, ale nie udało się zmapować statusu Twilio: {}",
          callSid, TwilioErrors.describe(e));
      status = CallSession.CallStatus.RINGING;
    }
    return CallSession.builder()
        .callId(callSid)
        .tenantId(tenantId)
        .agentId(agentId)
        .from(from)
        .to(to)
        .status(status)
        .startedAt(Instant.now())
        .contactId(contactId)
        .direction("OUTBOUND")
        .customerCallSid(callSid)  // SID wychodzącego połączenia klienta (CA...)
        .build();
  }

  /**
   * {@inheritDoc}
   *
   * <p>Odebranie połączenia realizowane jest dwuetapowo:
   * <ol>
   *   <li>Aktualizacja lokalnego stanu sesji na ACTIVE.</li>
   *   <li>Wywołanie Twilio REST API – agent wchodzi do nazwanej konferencji Twilio
   *       jako moderator ({@code startConferenceOnEnter="true"}), co powoduje start
   *       konferencji i połączenie audio z klientem czekającym w tej samej konferencji.</li>
   * </ol>
   *
   * <p>Nazwa konferencji: {@code contact-{contactId}} – zgodna z TwiML generowanym przez
   * {@link com.contactcenter.domain.ivr.IvrEngineService#buildWaitInConferenceTwiml}.
   *
   * <p>BE-355: adres agenta ({@link AgentVoiceAddressResolver}) jest rozstrzygany PRZED zmianą stanu.
   * Agent na kanale MOBILE bez żywego urządzenia nie ma celu dzwonienia: rzucamy
   * {@link NoDialTargetException} i nic nie zapisujemy (sesja i kontakt zostają jak były, kontakt ASSIGNED wraca
   * do kolejki przez {@code ContactAssignmentMonitor}), a kontroler odpowiada 409 {@code NO_DIAL_TARGET} i nie
   * wykonuje {@code assignAgent}.
   *
   * <p>Błąd Twilio przy zestawianiu połączenia z agentem (już po rozstrzygnięciu adresu) jest logowany jako
   * ERROR, ale nie przerywa przepływu – lokalny stan sesji pozostaje ACTIVE.
   *
   * @throws NoDialTargetException gdy agent nie ma celu dzwonienia (stan bez zmian)
   * @throws TelephonyException gdy sesja nie istnieje lub połączenie jest już zakończone
   */
  @Override
  public void answerCall(String callId, UUID agentId) {
    CallSession session = requireSession(callId);

    if (session.getStatus() == CallSession.CallStatus.ENDED) {
      throw new TelephonyException(callId, "Nie można odebrać zakończonego połączenia: " + callId);
    }
    if (session.getStatus() == CallSession.CallStatus.ACTIVE) {
      log.debug("[TwilioAdapter] Połączenie {} już aktywne, ignoruję answerCall", callId);
      return;
    }

    // BE-355 (M1): the dial target BEFORE any state change. Consultation legs join through their own TwiML (no dial),
    // a session without contact or agent dials nothing (warned below), so neither needs an address.
    UUID effectiveAgentId = agentId != null ? agentId : session.getAgentId();
    AgentVoiceAddress agentAddress = null;
    if (!"CONSULTATION".equals(session.getDirection()) && session.getContactId() != null
        && effectiveAgentId != null) {
      agentAddress = resolveAgentAddress(session.getTenantId(), effectiveAgentId).orElse(null);
      if (agentAddress == null) {
        log.warn("[TwilioAdapter] answerCall odrzucony - agent bez celu dzwonienia (kanał MOBILE bez żywego "
            + "urządzenia): callId={}, agentId={}, contactId={}", callId, effectiveAgentId, session.getContactId());
        repairStaleVoiceEndpoint(callId, session.getTenantId(), effectiveAgentId);
        throw new NoDialTargetException(callId, effectiveAgentId);
      }
      // BE-356 (M1): a MOBILE agent's phone is rung ONLY by the server-side ring-first leg (assignment) - never by the
      // browser "Answer" button. Dialling here would ring the same device a second time and the controller would make
      // the contact ACTIVE regardless of the leg. Refused BEFORE any state change (409 ANSWER_ON_MOBILE); the
      // controller does not run assignAgent. A refusal rather than an idempotent no-op: a no-op 200 would make the
      // web UI show an answered call that nobody has answered.
      if (agentAddress.channel() == VoiceEndpoint.MOBILE) {
        log.info("[TwilioAdapter] answerCall odrzucony - agent na kanale MOBILE odbiera w aplikacji: callId={}, "
            + "agentId={}, contactId={}", callId, effectiveAgentId, session.getContactId());
        throw new AnswerOnMobileException(callId, effectiveAgentId);
      }
    }

    // Uzupełnij agentId w sesji – może być null dla połączeń przychodzących przed przydziałem
    CallSession updated = session
        .withStatus(CallSession.CallStatus.ACTIVE)
        .withAnsweredAt(Instant.now())
        .withAgentId(agentId != null ? agentId : session.getAgentId());
    saveSession(updated);

    log.info("[TwilioAdapter] Połączenie odebrane (lokalny stan): callId={}, tenant={}, agentId={}",
        callId, updated.getTenantId(), updated.getAgentId());

    // Zestawianie audio przez Twilio Conference – agent wchodzi do konferencji jako moderator.
    // Wymaga contactId (do nazwy konferencji) i agentId (do tożsamości Twilio Client).
    //
    // OUTBOUND race condition fix:
    // Dla połączeń wychodzących klient może jeszcze dzwonić gdy agent klika "Odbierz".
    // Twilio nie pozwala wejść do konferencji zanim klient fizycznie odbierze — klient
    // pozostałby w pętli muzyki oczekiwania (startConferenceOnEnter="false").
    // Dlatego dla OUTBOUND dialAgentIntoConference() jest wywoływana DOPIERO w
    // handleWebhookStatusUpdate() gdy Twilio potwierdzi odebranie przez klienta (in-progress).
    // agentId musi być zapisany w sesji JUŻ TERAZ – sessions.put() powyżej to gwarantuje.
    boolean isOutbound = "OUTBOUND".equals(updated.getDirection());

    // Blind transfer do agenta: sesja ma direction=OUTBOUND (z oryginalnego połączenia wychodzącego),
    // ale poprzedni status to TRANSFERRED – oznacza to, że klient jest już w nowej konferencji
    // (transferToAgentViaConference przekierował go przez TwiML <Conference startConferenceOnEnter="false">).
    // W tym przypadku agent powinien dołączyć natychmiast, analogicznie do INBOUND.
    // Czekanie na webhook in-progress nie ma tu sensu – ten webhook dotyczy odebrania przez klienta,
    // a klient już jest w konferencji (połączenie Twilio jest w stanie in-progress od dawna).
    boolean isTransferredSession = session.getStatus() == CallSession.CallStatus.TRANSFERRED;

    if (isOutbound && !isTransferredSession) {
      // Sprawdź czy klient już odebrał (status ACTIVE w poprzedniej sesji oznacza że
      // webhook in-progress dotarł PRZED answerCall — rzadki przypadek gdy klient szybko odbiera).
      // Sprawdzamy session (stan PRZED aktualizacją) bo klient-webhook aktualizuje status na ACTIVE.
      boolean clientAlreadyAnswered = session.getStatus() == CallSession.CallStatus.ACTIVE
          || (session.getAnsweredAt() != null);
      if (clientAlreadyAnswered && updated.getContactId() != null && updated.getAgentId() != null) {
        log.info("[TwilioAdapter] OUTBOUND answerCall: klient już odebrał wcześniej (status={}), " +
                 "wchodzę do konferencji natychmiast. callId={}",
            session.getStatus(), callId);
        dialAgentIntoConference(updated, agentAddress);
      } else {
        log.info("[TwilioAdapter] OUTBOUND answerCall: agent {} gotowy i czeka na odebranie przez klienta. " +
                 "dialAgentIntoConference() nastąpi gdy webhook in-progress dotrze. callId={}",
            updated.getAgentId(), callId);
      }
    } else {
      // INBOUND lub OUTBOUND po transferze: klient już czeka w konferencji — wejdź natychmiast.
      // Przypadek transferu: session.status=TRANSFERRED oznacza że transferToAgentViaConference()
      // przekierował klienta do nowej konferencji contact-{newContactId} i czeka na agenta.
      if (updated.getContactId() != null && updated.getAgentId() != null) {
        if ("CONSULTATION".equals(updated.getDirection())) {
          // Agent2 joins conference automatically via second-leg TwiML — no additional dial needed
          log.info("[TwilioAdapter] Consultation leg answered by Agent2 – joins conference via TwiML: callId={}",
                   callId);
          // Notify Agent1 immediately so their "Przekaż" button activates.
          // answerCall() fires before the in-progress webhook, so publishing here avoids
          // the answeredAt != null race that would block the webhook-based path.
          if (updated.getContactId() != null) {
            final UUID cTenantId  = updated.getTenantId();
            final UUID cContactId = updated.getContactId();
            final String cCallId  = callId;
            final String cFrom    = updated.getFrom();
            final String cTo      = updated.getTo();
            try {
              contactService.findContactEntity(cContactId, cTenantId)
                  .map(Contact::getAgentId)
                  .ifPresent(originatingAgentId -> {
                    log.info("[TwilioAdapter] Konsultacja odebrana – CALL_CONSULT_ANSWERED do inicjatora: agentId={}, callId={}",
                             originatingAgentId, cCallId);
                    eventPublisher.publishConsultAnswered(
                        cCallId, cTenantId, originatingAgentId, cContactId, cFrom, cTo);
                  });
            } catch (Exception e) {
              log.warn("[TwilioAdapter] Błąd wysyłania CALL_CONSULT_ANSWERED (answerCall): callId={}, error={}", callId, TwilioErrors.describe(e));
            }
          }
        } else {
          if (isTransferredSession) {
            log.info("[TwilioAdapter] OUTBOUND-TRANSFER answerCall: sesja po blind transferze, " +
                     "klient czeka w konferencji – wchodzę natychmiast. callId={}, contactId={}, agentId={}",
                callId, updated.getContactId(), updated.getAgentId());
          }
          dialAgentIntoConference(updated, agentAddress);
        }
      } else {
        log.warn("[TwilioAdapter] INBOUND/TRANSFER: brak contactId lub agentId w sesji – pomijam dial agenta do konferencji: " +
                 "callId={}, contactId={}, agentId={}",
            callId, updated.getContactId(), updated.getAgentId());
      }
    }

    eventPublisher.publishAnswered(callId, updated.getTenantId(),
        updated.getAgentId(), updated.getFrom(), updated.getTo());
  }

  /**
   * BE-355: the customer of an OUTBOUND call answered but the agent has no dial target (MOBILE without a live device).
   * Safe outcome: the contact goes to ERROR (terminal, the later {@code completed} callback leaves it) and the
   * customer's leg is ended, so nobody waits in an empty conference. Failures here are logged, never thrown (this
   * runs inside the Twilio webhook).
   *
   * <p>BE-416: when the call belongs to a CAMPAIGN (the dialer's call state exists), the campaign record also goes back
   * to a retryable state without consuming an attempt, and the dialer's agent reservation is released
   * ({@code DialerCallbackHandler#releaseCallAbortedWithoutAgentTarget}); a manual call only gets the ERROR contact.
   */
  private void abortOutboundWithoutDialTarget(CallSession session) {
    log.warn("[TwilioAdapter] OUTBOUND in-progress: agent bez celu dzwonienia (kanał MOBILE bez żywego urządzenia) "
        + "- kończę połączenie klienta: callId={}, agentId={}, contactId={}",
        session.getCallId(), session.getAgentId(), session.getContactId());
    try {
      contactService.updateContactStatusOnTelephonyEvent(
          session.getContactId(), session.getTenantId(), "ERROR", Instant.now());
    } catch (Exception e) {
      log.warn("[TwilioAdapter] Nie udało się oznaczyć kontaktu ERROR (brak celu dzwonienia): callId={}, "
          + "contactId={}, error={}", session.getCallId(), session.getContactId(), TwilioErrors.describe(e));
    }
    releaseCampaignRecord(session);
    endCustomerLeg(session);
  }

  /**
   * BE-360: the leg of an outbound call of a MOBILE agent is ended by the coordinator (cancel while it rings).
   * A read / write failure falls back to the direct end of the leg.
   */
  private boolean endedByCoordinator(CallSession session) {
    // no agentCallSid condition: a concurrent callback may have overwritten it (read-modify-write of the session)
    if (session.getContactId() == null || !"OUTBOUND".equals(session.getDirection())) {
      return false;
    }
    try {
      return requireRingFirst().findCurrentAttempt(session.getTenantId(), session.getContactId())
          .filter(com.contactcenter.domain.telephony.ringfirst.AgentLeg::outbound).isPresent()
          && requireRingFirst().onCustomerHangup(session.getTenantId(), session.getContactId());
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Ring-first: błąd kończenia nogi przy rozłączeniu: callId={}, error={}",
          session.getCallId(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
      return false;
    }
  }

  /**
   * BE-360: whether the customer's answer belongs to a call whose agent leg was already rung (MOBILE, ADR-20). Then the
   * contact becomes ACTIVE, or the call is given up when that leg is already over. A read failure counts as "no leg"
   * (the path of the other outbound calls).
   */
  private boolean handledByOutboundAgentLeg(CallSession session) {
    Optional<com.contactcenter.domain.telephony.ringfirst.AgentLeg> leg;
    try {
      leg = requireRingFirst().findCurrentAttempt(session.getTenantId(), session.getContactId())
          .filter(com.contactcenter.domain.telephony.ringfirst.AgentLeg::outbound);
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się odczytać nogi agenta: callId={}, error={}", session.getCallId(),
          TwilioErrors.describe(e));
      if (!isMobileAgent(session)) {
        return false;
      }
      // the phone of a MOBILE agent is rung only by ring-first: never dial it from here on an unknown state
      setContactActive(session);
      return true;
    }
    if (leg.isEmpty()) {
      return false;
    }
    if (leg.get().status() == com.contactcenter.domain.telephony.ringfirst.AgentLegStatus.ENDED
        && !awaitsTakeover(leg.get())) {
      try {
        abortOutboundCall(session.getTenantId(), session.getContactId(), true);
      } catch (RuntimeException e) {
        log.error("[TwilioAdapter] Nie udało się przerwać połączenia (ponowi rekoncyliacja): callId={}, error={}",
            session.getCallId(), TwilioErrors.describe(e));
        requireRingFirst().watchAbortRetry(session.getTenantId(), session.getContactId());
      }
    } else {
      setContactActive(session);
    }
    return true;
  }

  /** BE-433: an unanswered dialer leg: another agent takes the call over (or the coordinator gives it up). */
  private static boolean awaitsTakeover(com.contactcenter.domain.telephony.ringfirst.AgentLeg leg) {
    return leg.takeover() && leg.answeredAt() == null
        && leg.outcome() != com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome.NOT_CREATED;
  }

  /**
   * BE-433: the customer of a dialer / callback call answered and hung up before any phone took the call. Releases the
   * campaign record / callback without consuming the attempt.
   *
   * @return whether that was the case
   */
  private boolean releaseIfNoAgentTookDialerCall(CallSession session) {
    if (!"OUTBOUND".equals(session.getDirection()) || session.getClientAnsweredAt() == null
        || session.getContactId() == null) {
      return false;
    }
    boolean noAgent;
    try {
      noAgent = requireRingFirst().findCurrentAttempt(session.getTenantId(), session.getContactId())
          .filter(leg -> leg.takeover() && leg.answeredAt() == null).isPresent();
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się odczytać nogi agenta: callId={}, error={}", session.getCallId(),
          TwilioErrors.describe(e));
      return false;
    }
    if (noAgent) {
      releaseCampaignRecord(session);
    }
    return noAgent;
  }

  /** {@inheritDoc} */
  @Override
  public void reassignCallAgent(String callId, UUID agentId) {
    updateSession(requireSession(callId).getCallId(), null, session -> session.withAgentId(agentId));
  }

  /** {@inheritDoc} */
  @Override
  public void bindAgentLeg(UUID tenantId, UUID contactId, String legSid) {
    updateSession(requireSession(contactId.toString()).getCallId(), null,
        session -> session.withAgentCallSid(legSid).withConferenceName("contact-" + contactId));
  }

  /**
   * Compare-and-set of the stored session ({@code WATCH}): the change is applied to what is stored NOW, so a
   * concurrent writer (webhook, takeover) is not overwritten.
   *
   * @param ifMissing what to apply the change to when nothing is stored; {@code null} = that is an error
   * @return the session as written
   */
  @SuppressWarnings("unchecked")
  private CallSession updateSession(String callId, CallSession ifMissing,
      java.util.function.UnaryOperator<CallSession> change) {
    String key = SESSION_KEY_PREFIX + callId;
    for (int attempt = 0; attempt < 5; attempt++) {
      CallSession written = redisTemplate.execute(new SessionCallback<CallSession>() {
        @Override
        public CallSession execute(RedisOperations operations) {
          operations.watch(key);
          Object raw = operations.opsForValue().get(key);
          CallSession current = raw instanceof CallSession stored ? stored : ifMissing;
          if (current == null) {
            operations.unwatch();
            throw new TelephonyException(callId, "Sesja połączenia nie istnieje: " + callId);
          }
          CallSession next = change.apply(current);
          operations.multi();
          operations.opsForValue().set(key, next, RedisConfig.TTL_CALL_SESSION);
          List<Object> results = operations.exec();
          return results != null && !results.isEmpty() ? next : null;
        }
      });
      if (written != null) {
        indexByContact(written);
        return written;
      }
    }
    throw new TelephonyException(callId, "Sesja połączenia zmienia się zbyt często: " + callId);
  }

  /** A failing lookup counts as "not MOBILE": the caller's path resolves the address again and handles the error. */
  private boolean isMobileAgent(CallSession session) {
    try {
      return resolveAgentAddress(session.getTenantId(), session.getAgentId())
          .filter(address -> address.channel() == VoiceEndpoint.MOBILE).isPresent();
    } catch (RuntimeException e) {
      return false;
    }
  }

  private void setContactActive(CallSession session) {
    try {
      contactService.updateContactStatusIfNotTerminal(session.getContactId(), session.getTenantId(), "ACTIVE", null);
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie udało się ustawić kontaktu ACTIVE: contactId={}, error={}",
          session.getContactId(), TwilioErrors.describe(e));
    }
  }

  /**
   * TwiML of the agent leg: the agent joins the customer's conference {@code contact-{contactId}} as its moderator
   * (the same for the browser path, {@link #dialAgentIntoConference}, and for the ring-first leg, BE-356). Recording
   * is optional ({@code twilio.recording-enabled}).
   */
  private String buildAgentConferenceTwiml(UUID tenantId, String conferenceName) {
    // Buduj atrybuty <Conference> dynamicznie – nagrywanie jest opcjonalne.
    // record="record-from-start" powoduje że Twilio nagrywa całą konferencję
    // i po jej zakończeniu wysyła POST na recordingStatusCallback z ConferenceSid (CF...)
    // i RecordingUrl. Bez tego atrybutu handleRecordingCallback nigdy nie dostanie
    // CF... powiązanego z kontaktem i nie będzie mógł zapisać recording_url do DB.
    StringBuilder conferenceAttrs = new StringBuilder();
    conferenceAttrs.append("startConferenceOnEnter=\"true\" endConferenceOnExit=\"true\"");

    if (twilioProperties.isRecordingEnabled()) {
      conferenceAttrs.append(" record=\"record-from-start\"");
      String callbackBase = buildRawWebhookBaseUrl(tenantId);
      if (StringUtils.hasText(callbackBase)) {
        // URL musi zawierać tenantId – controller parsuje go z query param
        String recordingCallbackUrl = callbackBase + "/recording?tenantId="
            + tenantId.toString();
        conferenceAttrs.append(" recordingStatusCallback=\"")
            .append(recordingCallbackUrl)
            .append("\"");
        conferenceAttrs.append(" recordingStatusCallbackMethod=\"POST\"");
        log.debug("[TwilioAdapter] Nagrywanie konferencji włączone: conference={}, recordingCallbackUrl={}",
            conferenceName, recordingCallbackUrl);
      } else {
        log.warn("[TwilioAdapter] recording-enabled=true, ale twilio.status-callback-url nie jest " +
                 "skonfigurowany – nagranie nie będzie mogło być zapisane do DB. " +
                 "Ustaw twilio.status-callback-url w konfiguracji.");
      }
    }

    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<Response><Dial>"
        + "<Conference " + conferenceAttrs + ">"
        + conferenceName
        + "</Conference>"
        + "</Dial></Response>";
  }

  /**
   * Inicjuje połączenie Twilio do agenta (Twilio Client SDK) i wchodzi go do konferencji.
   *
   * <p>Agent dołącza jako moderator ({@code startConferenceOnEnter="true"}), co powoduje
   * start konferencji i zestawienie audio z klientem czekającym z parametrem
   * {@code startConferenceOnEnter="false"}.
   *
   * @param session      aktywna sesja połączenia z ustawionym contactId i agentId
   * @param agentAddress adres agenta już rozstrzygnięty przez {@link AgentVoiceAddressResolver} (nigdy null)
   */
  private void dialAgentIntoConference(CallSession session, AgentVoiceAddress agentAddress) {
    String conferenceName = "contact-" + session.getContactId().toString();
    String agentClientId = agentAddress.identity();

    String agentTwiml = buildAgentConferenceTwiml(session.getTenantId(), conferenceName);

    // BE-359: the real leg of this call (phone or browser), so that the campaign path knows whether the agent needs
    // the server-side return from AFTER_CONTACT; never throws (best effort)
    requireMobileAfterContact().recordCallLeg(session.getTenantId(), agentAddress.userId(), session.getCallId(),
        agentAddress.channel() == VoiceEndpoint.MOBILE);

    log.info("[TwilioAdapter] Dzwonię do agenta przez Twilio Client: agentClientId={}, conference={}",
        agentClientId, conferenceName);

    try {
      final String finalAgentTwiml = agentTwiml;
      String agentCallSid = executeWithRetry("dialAgentIntoConference:" + agentClientId, () ->
          Call.creator(
              new PhoneNumber(agentAddress.dialTarget()),
              new PhoneNumber(resolvePhoneNumber(session.getTenantId())),
              new Twiml(finalAgentTwiml)
          ).create(resolveRestClient(session.getTenantId())).getSid()
      );

      log.info("[TwilioAdapter] Połączenie do agenta zainicjowane: agentClientId={}, conference={}, agentCallSid={}",
          agentClientId, conferenceName, agentCallSid);

      // Zapisz SID nogi agenta i nazwę konferencji w sesji Redis.
      // conferenceName musi być utrwalone, żeby executeAttendedTransfer() i bridgeCalls()
      // znalazły właściwą konferencję nawet po updateSessionContact() (która zmienia contactId).
      updateSession(session.getCallId(), session,
          current -> current.withAgentCallSid(agentCallSid).withConferenceName(conferenceName));

      // Przejście ASSIGNED → ACTIVE: faktyczne zestawienie audio potwierdzono przez Twilio API.
      // ContactAssignmentMonitor przestaje monitorować ten kontakt (sprawdza tylko status=ASSIGNED).
      if (session.getContactId() != null) {
        try {
          contactService.updateContactStatusOnTelephonyEvent(
              session.getContactId(), session.getTenantId(), "ACTIVE", null);
          log.debug("[TwilioAdapter] Status kontaktu ASSIGNED→ACTIVE po dialAgentIntoConference: " +
                    "contactId={}", session.getContactId());
        } catch (Exception ex) {
          log.warn("[TwilioAdapter] Nie udało się zaktualizować statusu kontaktu ASSIGNED→ACTIVE: " +
                   "contactId={}, error={}", session.getContactId(), TwilioErrors.describe(ex));
        }
      }
    } catch (ApiException e) {
      log.error("[TwilioAdapter] Błąd Twilio API przy zestawianiu połączenia do agenta: " +
                "agentClientId={}, conference={}, code={}, message={}",
          agentClientId, conferenceName, e.getCode(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
      // Nie rzucamy wyjątku – lokalny stan sesji pozostaje ACTIVE,
      // a błąd jest widoczny w logach dla diagnostyki
    } catch (Exception e) {
      log.error("[TwilioAdapter] Nieoczekiwany błąd przy dial agenta do konferencji: " +
                "agentClientId={}, conference={}, error={}",
          agentClientId, conferenceName, TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  // =========================================================================
  // Ring-first (BE-356, ADR-17): noga agenta mobilnego przy przydziale
  // =========================================================================

  /**
   * {@inheritDoc}
   *
   * <p>The leg is created with {@code To = client:<identity>?contactId=..&label=..} (the spike confirmed that the query
   * reaches the app as {@code customParameters}); the label is built by
   * {@link com.contactcenter.domain.telephony.ringfirst.CallerLabel} (queue name + number masked to the last 3
   * digits, owner decision Q-4). The status callback goes to {@code <callback base>/agent-leg} and carries our attempt
   * id, so even a leg whose create response was lost is correlated. The request is sent ONCE: a second
   * {@code Calls.create} would ring the agent twice.
   *
   * <p>The conference TwiML is the browser path's ({@link #buildAgentConferenceTwiml}); the session is only linked to
   * the leg ({@code agentCallSid}, {@code conferenceName}) - status, answer time and the contact are untouched until
   * {@link #markAgentLegAnswered}.
   */
  @Override
  public AgentLegHandle startAgentLeg(AgentLegRequest request) {
    UUID tenantId = request.tenantId();
    CallSession session;
    try {
      session = requireSession(request.contactId().toString());
    } catch (TelephonyException e) {
      throw new AgentLegException.NotCreated("Brak sesji połączenia klienta dla kontaktu " + request.contactId(), e);
    }
    if (session.getStatus() == CallSession.CallStatus.ENDED) {
      throw new AgentLegException.NotCreated("Połączenie klienta już zakończone: " + session.getCallId(), null);
    }
    String callbackBase = buildRawWebhookBaseUrl(tenantId);
    if (!StringUtils.hasText(callbackBase)) {
      // without the callback nobody would learn that the phone rang or was answered: do not ring blind
      throw new AgentLegException.NotCreated("Brak twilio.status-callback-url - ring-first bez callbacków jest "
          + "niemożliwy", null);
    }
    String conferenceName = "contact-" + request.contactId();
    TwilioRestClient client;
    com.twilio.rest.api.v2010.account.CallCreator creator;
    try {
      client = resolveAgentLegCreateClient(tenantId);
      String to = request.address().dialTarget() + "?contactId=" + request.contactId()
          + "&label=" + java.net.URLEncoder.encode(request.label(), java.nio.charset.StandardCharsets.UTF_8)
              .replace("+", "%20")
          + (request.outbound() ? "&intent=outbound" : "");
      creator = Call.creator(new PhoneNumber(to), new PhoneNumber(resolvePhoneNumber(tenantId)),
          new Twiml(buildAgentConferenceTwiml(tenantId, conferenceName)));
    } catch (RuntimeException e) {
      throw new AgentLegException.NotCreated("Nie można przygotować nogi agenta: " + TwilioErrors.describe(e), e);
    }
    configureAgentLegCreator(creator, request, callbackBase);

    String legSid;
    try {
      legSid = creator.create(client).getSid();
    } catch (ApiException | ApiConnectionException e) {
      // BE-311 / BE-377: a network error (no code / status, IOException cause, lost response) is NOT a rejection
      if (TwilioErrors.certainlyNotApplied(e)) {
        throw new AgentLegException.NotCreated("Twilio odrzuciło utworzenie nogi agenta: " + TwilioErrors.describe(e), e);
      }
      throw new AgentLegException.OutcomeUnknown("Brak odpowiedzi Twilio przy tworzeniu nogi agenta: "
          + TwilioErrors.describe(e), e);
    }
    log.info("[TwilioAdapter] Noga agenta mobilnego utworzona: legSid={}, contactId={}, agentId={}, attemptId={}",
        maskSid(legSid), request.contactId(), request.agentId(), request.attemptId());
    try {
      updateSession(session.getCallId(), session,
          current -> current.withAgentCallSid(legSid).withConferenceName(conferenceName));
    } catch (RuntimeException e) {
      // the leg exists: never fail the caller after a successful create (it would be taken for "not created")
      log.warn("[TwilioAdapter] Noga {} utworzona, ale zapis sesji w Redis nie powiódł się: {}", legSid,
          TwilioErrors.describe(e));
    }
    return new AgentLegHandle(legSid, session.getCallId());
  }

  /**
   * Callbacks and the ring time of the agent leg. BE-357: the provider {@code timeout} is the tenant's ring time that
   * the attempt carries (the monitor shield of the attempt is derived from the same number); a request without one
   * falls back to the configured default.
   */
  void configureAgentLegCreator(com.twilio.rest.api.v2010.account.CallCreator creator, AgentLegRequest request,
                                String callbackBase) {
    creator.setStatusCallback(URI.create(callbackBase + "/agent-leg?tenantId=" + request.tenantId()
        + "&attemptId=" + request.attemptId()));
    creator.setStatusCallbackMethod(com.twilio.http.HttpMethod.POST);
    creator.setStatusCallbackEvent(List.of("initiated", "ringing", "answered", "completed"));
    creator.setTimeout(request.ringTimeoutSeconds() > 0 ? request.ringTimeoutSeconds()
        : ringFirstProperties.getRingTimeoutSeconds());
  }

  /**
   * {@inheritDoc}
   *
   * <p>{@code canceled} on a ringing leg, {@code completed} on an answered one (spike W0: cancel is a no-op after the
   * answer). A refusal of a cancel because the leg is no longer ringing is reported as "not accepted": the answer
   * callback that follows ends it with {@code completed}.
   */
  @Override
  public boolean endAgentLeg(UUID tenantId, String legSid, AgentLegEndMode mode) {
    Call.UpdateStatus status = mode == AgentLegEndMode.CANCEL ? Call.UpdateStatus.CANCELED
        : Call.UpdateStatus.COMPLETED;
    try {
      Call.updater(legSid).setStatus(status).update(resolveRestClient(tenantId));
      log.info("[TwilioAdapter] Noga agenta zakończona ({}): legSid={}", status, maskSid(legSid));
      return true;
    } catch (ApiException e) {
      if (TwilioErrors.isNotFound(e)) {
        return true; // already gone
      }
      log.warn("[TwilioAdapter] Twilio nie przyjęło zakończenia nogi agenta ({}): legSid={}, code={}, status={}",
          status, maskSid(legSid), e.getCode(), e.getStatusCode());
      return false;
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Błąd przy kończeniu nogi agenta ({}): legSid={}, error={}", status,
          maskSid(legSid), TwilioErrors.describe(e));
      return false;
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>One request with short timeouts ({@code telephony.ring-first.fetch-*-timeout}); a 404 is "the provider has no such
   * leg", every other failure propagates (unknown state, never taken for "gone").
   */
  @Override
  public Optional<AgentLegSnapshot> fetchAgentLeg(UUID tenantId, String legSid) {
    try {
      Call call = Call.fetcher(legSid).fetch(resolveAgentLegFetchClient(tenantId));
      return Optional.of(new AgentLegSnapshot(call.getStatus() == null ? null : call.getStatus().toString()));
    } catch (ApiException e) {
      if (TwilioErrors.isNotFound(e)) {
        return Optional.empty();
      }
      throw e;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void markAgentLegAnswered(UUID tenantId, UUID contactId, UUID agentId) {
    CallSession session = requireSession(contactId.toString());
    if (session.getStatus() == CallSession.CallStatus.ENDED) {
      log.info("[TwilioAdapter] Agent odebrał nogę, ale połączenie klienta już zakończone: callId={}",
          session.getCallId());
      return;
    }
    Instant answeredAt = Instant.now();
    CallSession updated = updateSession(session.getCallId(), session,
        current -> current.getStatus() == CallSession.CallStatus.ENDED ? current
            : current.withStatus(CallSession.CallStatus.ACTIVE).withAgentId(agentId)
                .withAnsweredAt(current.getAnsweredAt() != null ? current.getAnsweredAt() : answeredAt));
    if (updated.getStatus() == CallSession.CallStatus.ENDED) {
      return; // the customer hung up meanwhile
    }
    eventPublisher.publishAnswered(updated.getCallId(), updated.getTenantId(), agentId, updated.getFrom(),
        updated.getTo());
  }

  /** {@inheritDoc} Only {@code answeredAt}; status, agent and events are left alone. */
  @Override
  public void recordAgentLegAnswerTime(UUID tenantId, UUID contactId) {
    CallSession session = requireSession(contactId.toString());
    if (session.getStatus() == CallSession.CallStatus.ENDED || session.getAnsweredAt() != null) {
      return;
    }
    Instant answeredAt = Instant.now();
    updateSession(session.getCallId(), session,
        current -> current.getAnsweredAt() != null ? current : current.withAnsweredAt(answeredAt));
  }

  /**
   * {@inheritDoc}
   *
   * <p>Rozłącza połączenie przez Twilio REST API (ustawia status na {@code completed}).
   * Idempotentne – wywołanie na już zakończonym połączeniu nie rzuca wyjątku.
   *
   * @throws TelephonyException gdy sesja nie istnieje lub Twilio API zwróci błąd
   */
  @Override
  public void hangupCall(String callId) {
    CallSession session = requireSession(callId);

    if (session.getStatus() == CallSession.CallStatus.ENDED) {
      log.debug("[TwilioAdapter] Połączenie {} już zakończone, ignoruję hangupCall", callId);
      return;
    }

    String twilioCallSid = session.getCallId();
    log.info("[TwilioAdapter] Rozłączam połączenie: callId={}, twilioCallSid={}, tenant={}", callId, twilioCallSid, session.getTenantId());

    try {
      completeCallRetryingOnNetworkError(twilioCallSid, session.getTenantId());
    }
    catch (ApiConnectionException e) {
      log.error("[TwilioAdapter] hangupCall: brak odpowiedzi Twilio po ponowieniu: callId={}, twilioCallSid={}, "
          + "message={}", callId, twilioCallSid, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new CallStateUnknownException(callId,
          "Twilio nie odpowiedziało na rozłączenie połączenia: " + TwilioErrors.describe(e), e);
    }
    catch (ApiException e) {
      // Status 20404 = call already completed – traktuj idempotentnie
      if (TwilioErrors.isNotFound(e)) {
        log.debug("[TwilioAdapter] Połączenie {} już zakończone po stronie Twilio ({})",
            twilioCallSid, e.getCode());
      }
      else if (TwilioErrors.isNetworkError(e)) {
        // BE-311: Twilio never answered (twice): the call may still be live. Distinct type so the caller does not
        // report success; the session stays untouched (not ENDED).
        log.error("[TwilioAdapter] hangupCall: brak odpowiedzi Twilio po ponowieniu: callId={}, twilioCallSid={}, "
            + "message={}", callId, twilioCallSid, TwilioErrors.describe(e), TwilioErrors.scrub(e));
        throw new CallStateUnknownException(callId,
            "Twilio nie odpowiedziało na rozłączenie połączenia: " + TwilioErrors.describe(e), e);
      }
      else {
        log.error("[TwilioAdapter] Błąd Twilio API przy hangupCall: callId={}, twilioCallSid={}, code={}, message={}",
            callId, twilioCallSid, e.getCode(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
        throw new TelephonyException(callId,
            "Nie można rozłączyć połączenia przez Twilio: " + TwilioErrors.describe(e), e);
      }
    }

    // Rozłącz nogę agenta (CA_agent) – noga klienta (CA_klient) jest już zakończona powyżej.
    // CA_agent ma endConferenceOnExit="true", więc bez jej jawnego zakończenia konferencja
    // pozostałaby aktywna po stronie Twilio i callbacki /conference + /recording nigdy by nie dotarły.
    String agentCallSid = session.getAgentCallSid();
    if (endedByCoordinator(session)) {
      log.debug("[TwilioAdapter] Nogę agenta kończy koordynator ring-first: callId={}", callId);
    } else if (agentCallSid != null) {
      try {
        Call.updater(agentCallSid)
            .setStatus(Call.UpdateStatus.COMPLETED)
            .update(resolveRestClient(session.getTenantId()));
        log.info("[TwilioAdapter] Noga agenta rozłączona: agentCallSid={}, contactId={}",
            agentCallSid, session.getContactId());
      } catch (ApiException e) {
        if (TwilioErrors.isNotFound(e)) {
          log.debug("[TwilioAdapter] Noga agenta {} już zakończona ({})", agentCallSid, e.getCode());
        } else {
          log.warn("[TwilioAdapter] Błąd przy rozłączeniu nogi agenta: agentCallSid={}, code={}, msg={}",
              agentCallSid, e.getCode(), TwilioErrors.describe(e));
        }
      }
    } else {
      log.warn("[TwilioAdapter] Brak agentCallSid w sesji – noga agenta nie zostanie rozłączona przez REST API. callId={}", callId);
    }

    Instant endedAt = Instant.now();
    CallSession updated = session
        .withStatus(CallSession.CallStatus.ENDED)
        .withEndedAt(endedAt);
    saveSession(updated);
    if ("CONSULTATION".equals(updated.getDirection())) {
      clearSettledBridgeAttempt(updated);
    }

    // BE-360: a failed agent leg was already reported - its outcome stays and no second CALL_HANGUP goes out
    boolean alreadyReported = agentFailureReported(updated.getTenantId(), updated.getContactId());
    if (updated.getContactId() != null && !"CONSULTATION".equals(updated.getDirection())) {
      if (alreadyReported) {
        contactService.updateContactStatusIfNotTerminal(
            updated.getContactId(), updated.getTenantId(), "ERROR", endedAt);
      } else {
        contactService.updateContactStatusOnTelephonyEvent(
            updated.getContactId(), updated.getTenantId(),
            releaseIfNoAgentTookDialerCall(updated) ? "ABANDONED" : resolveContactEndStatus(updated), endedAt);
      }
      contactEventService.closeAgent(updated.getContactId(), updated.getTenantId());
      contactEventService.closeHold(updated.getContactId(), updated.getTenantId());
    }

    if ("CONSULTATION".equals(updated.getDirection()) && updated.getContactId() != null) {
      // Zamknij etap CONSULTING i ponownie otwórz AGENT dla Agent1 (wraca do rozmowy z klientem).
      contactEventService.closeConsulting(updated.getContactId(), updated.getTenantId());
      contactService.findContactEntity(updated.getContactId(), updated.getTenantId())
          .ifPresent(contact -> {
            if (contact.getAgentId() != null) {
              contactEventService.openAgent(
                  updated.getContactId(), updated.getTenantId(), contact.getAgentId(), null);
            }
          });
    }

    if ("CONSULTATION".equals(updated.getDirection()) && updated.getAgentId() != null) {
      // Konsultacja anulowana przed bridge – Agent2 wraca do AVAILABLE bez ekranu ACW.
      // Nie publikujemy CALL_HANGUP żeby frontend Agent2 nie przechodził do ACW.
      try {
        userService.setAgentAvailableAfterConsultCancelled(updated.getAgentId(), updated.getTenantId());
      } catch (Exception e) {
        log.warn("[TwilioAdapter] Nie udało się ustawić AVAILABLE dla Agent2 po anulowaniu konsultacji: " +
                 "agentId={}, error={}", updated.getAgentId(), TwilioErrors.describe(e));
      }
      eventPublisher.publishConsultCancelled(callId, updated.getTenantId(), updated.getAgentId(),
          updated.getContactId(), updated.getFrom(), updated.getTo());
    } else if (!alreadyReported) {
      eventPublisher.publishHangup(callId, updated.getContactId(),
          updated.getTenantId(), updated.getAgentId(),
          updated.getFrom(), updated.getTo(), "completed");
    }

    // Naprawa 3: Fallback pobierania nagrania po 90 sekundach.
    // Twilio wysyła recordingStatusCallback asynchronicznie (~2 min po zakończeniu).
    // Jeśli callback nie dotrze (restart, 502, timeout), nagranie nigdy nie trafia do DB.
    // Rozwiązanie: po hangup planujemy sprawdzenie nagrania przez Twilio REST API po 90s.
    if (twilioProperties.isRecordingEnabled() && updated.getContactId() != null) {
      scheduleRecordingFallback(callId, updated.getContactId(), updated.getTenantId());
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>Hold realizowany przez Twilio Conference Participant API ({@code hold=true/false}).
   * Algorytm identyczny jak {@link #muteCall} – wyszukujemy aktywną konferencję po friendly name
   * ({@code contact-{contactId}}), następnie aktualizujemy uczestnika (noga klienta) przez
   * {@link Participant#updater(String, String)} z parametrem {@code hold=true/false}.
   *
   * <p>UWAGA: hold jest ustawiany na nodze <strong>klienta</strong> (callId z sesji, nie agentCallSid).
   * Klient słyszy muzykę hold (holdUrl Twilio lub domyślna muzyka Twilio), agent pozostaje
   * w konferencji ale nie słyszy klienta. Pozwala to agentowi np. konsultować się z supervisorem.
   *
   * <p>Poprzednia implementacja używała {@code Call.updater(callId).setStatus(CANCELED/COMPLETED)},
   * co fizycznie kończyło nogę połączenia w konferencji i wywoływało {@code conference-end} callback
   * → kontakt był błędnie klasyfikowany jako ABANDONED.
   *
   * @throws TelephonyException gdy sesja jest w złym stanie, brak wymaganych danych sesji,
   *                            konferencja nie istnieje lub Twilio API zwróci błąd
   */
  @Override
  public void holdCall(String callId, boolean hold) {
    CallSession session = requireSession(callId);

    CallSession.CallStatus expectedStatus = hold
        ? CallSession.CallStatus.ACTIVE
        : CallSession.CallStatus.ON_HOLD;

    if (session.getStatus() != expectedStatus) {
      throw new TelephonyException(callId,
          String.format("Nie można %s połączenia %s w stanie %s",
              hold ? "wstrzymać" : "wznowić", callId, session.getStatus()));
    }

    if (session.getContactId() == null) {
      throw new TelephonyException(callId,
          "Nie można wykonać hold – brak contactId w sesji (nie można odtworzyć nazwy konferencji). callId=" + callId);
    }

    log.info("[TwilioAdapter] Hold: callId={}, hold={}", callId, hold);

    String conferenceName = session.getConferenceName() != null
        ? session.getConferenceName()
        : "contact-" + session.getContactId().toString();
    TwilioRestClient client = resolveRestClient(session.getTenantId());

    try {
      // Krok 1: znajdź aktywną konferencję po friendly name (nazewnictwo: "contact-{contactId}")
      // Uwaga: nie usuwać .setStatus(IN_PROGRESS) — od 13.07.2026 (Twilio advisory COMM-4957)
      // jest to i tak domyślne zachowanie listingu, ale jawne ustawienie zachowuje zgodność niezależnie od daty.
      ResourceSet<Conference> conferences = Conference.reader()
          .setFriendlyName(conferenceName)
          .setStatus(Conference.Status.IN_PROGRESS)
          .read(client);

      Conference conference = null;
      for (Conference c : conferences) {
        conference = c;
        break;
      }
      if (conference == null) {
        throw new TelephonyException(callId,
            "Nie znaleziono aktywnej konferencji Twilio dla contactId=" + session.getContactId()
            + " (conferenceName=" + conferenceName + ")");
      }

      String conferenceSid = conference.getSid();
      log.debug("[TwilioAdapter] Znaleziono konferencję do hold: conferenceName={}, conferenceSid={}",
          conferenceName, conferenceSid);

      // Krok 2: ustaw hold na nodze klienta (callId) przez Participant API.
      // Noga klienta identyfikowana jest przez callId przekazane do holdCall (CA... klienta).
      // Klient słyszy muzykę hold; agent pozostaje aktywny w konferencji.
      Participant.updater(conferenceSid, callId)
          .setHold(hold)
          .update(client);

      log.info("[TwilioAdapter] Hold uczestnika przez Twilio Participant API: " +
               "conferenceSid={}, clientCallSid={}, hold={}",
          conferenceSid, callId, hold);

    } catch (TelephonyException te) {
      throw te;
    } catch (ApiException e) {
      log.error("[TwilioAdapter] Błąd Twilio API przy holdCall: callId={}, hold={}, code={}, message={}",
          callId, hold, e.getCode(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wykonać hold przez Twilio: " + TwilioErrors.describe(e), e);
    } catch (Exception e) {
      log.error("[TwilioAdapter] Nieoczekiwany błąd przy holdCall: callId={}, hold={}, error={}",
          callId, hold, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wykonać hold: " + TwilioErrors.describe(e), e);
    }

    CallSession.CallStatus newStatus = hold
        ? CallSession.CallStatus.ON_HOLD
        : CallSession.CallStatus.ACTIVE;
    saveSession(session.withStatus(newStatus));

    UUID contactId = session.getContactId();
    UUID tenantId = session.getTenantId();
    if (contactId != null) {
      if (hold) {
        contactEventService.closeAgent(contactId, tenantId);
        contactEventService.openHold(contactId, tenantId);
      } else {
        contactEventService.closeHold(contactId, tenantId);
        contactEventService.openAgent(contactId, tenantId, session.getAgentId(), "");
      }
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>Wyciszenie/odciszenie uczestnika przez Twilio Conference Participant API.
   * Połączenia oparte są na konferencji Twilio (nazwa: {@code contact-{contactId}}),
   * dlatego mute realizowany jest przez {@link Participant#updater(String, String)}
   * z parametrem {@code muted=true/false}.
   *
   * <p>Algorytm:
   * <ol>
   *   <li>Wyszukaj aktywną konferencję Twilio po friendly name ({@code conferenceName}).
   *   <li>Zaktualizuj uczestnika ({@code agentCallSid}) przez Participant API.
   * </ol>
   *
   * @throws TelephonyException gdy sesja nie jest aktywna, brak agentCallSid/contactId,
   *                            konferencja nie istnieje lub Twilio API zwróci błąd
   */
  @Override
  public void muteCall(String callId, boolean mute) {
    CallSession session = requireSession(callId);

    if (session.getStatus() != CallSession.CallStatus.ACTIVE
        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
      throw new TelephonyException(callId,
          "Nie można wyciszyć nieaktywnego połączenia: " + callId);
    }

    log.info("[TwilioAdapter] Mute: callId={}, mute={}", callId, mute);

    String agentCallSid = session.getAgentCallSid();
    if (agentCallSid == null) {
      throw new TelephonyException(callId,
          "Nie można wyciszyć połączenia – brak agentCallSid w sesji (agent nie dołączył jeszcze do konferencji). callId=" + callId);
    }

    if (session.getContactId() == null) {
      throw new TelephonyException(callId,
          "Nie można wyciszyć połączenia – brak contactId w sesji (nie można odtworzyć nazwy konferencji). callId=" + callId);
    }

    String conferenceName = session.getConferenceName() != null
        ? session.getConferenceName()
        : "contact-" + session.getContactId().toString();
    TwilioRestClient client = resolveRestClient(session.getTenantId());

    try {
      // Krok 1: znajdź aktywną konferencję po friendly name (nazewnictwo: "contact-{contactId}")
      // Uwaga: nie usuwać .setStatus(IN_PROGRESS) — od 13.07.2026 (Twilio advisory COMM-4957)
      // jest to i tak domyślne zachowanie listingu, ale jawne ustawienie zachowuje zgodność niezależnie od daty.
      ResourceSet<Conference> conferences = Conference.reader()
          .setFriendlyName(conferenceName)
          .setStatus(Conference.Status.IN_PROGRESS)
          .read(client);

      Conference conference = null;
      for (Conference c : conferences) {
        conference = c;
        break;
      }
      if (conference == null) {
        throw new TelephonyException(callId,
            "Nie znaleziono aktywnej konferencji Twilio dla contactId=" + session.getContactId()
            + " (conferenceName=" + conferenceName + ")");
      }

      String conferenceSid = conference.getSid();
      log.debug("[TwilioAdapter] Znaleziono konferencję: conferenceName={}, conferenceSid={}",
          conferenceName, conferenceSid);

      // Krok 2: wycisz/odcisz uczestnika (noga agenta) przez Participant API
      Participant.updater(conferenceSid, agentCallSid)
          .setMuted(mute)
          .update(client);

      log.info("[TwilioAdapter] Uczestnik wyciszony przez Twilio Participant API: " +
               "conferenceSid={}, agentCallSid={}, mute={}",
          conferenceSid, agentCallSid, mute);

    } catch (TelephonyException te) {
      throw te;
    } catch (ApiException e) {
      log.error("[TwilioAdapter] Błąd Twilio API przy muteCall: callId={}, mute={}, code={}, message={}",
          callId, mute, e.getCode(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wyciszyć połączenia przez Twilio: " + TwilioErrors.describe(e), e);
    } catch (Exception e) {
      log.error("[TwilioAdapter] Nieoczekiwany błąd przy muteCall: callId={}, mute={}, error={}",
          callId, mute, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wyciszyć połączenia: " + TwilioErrors.describe(e), e);
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>Transfer blind realizowany przez aktualizację TwiML z {@code <Dial>} do {@code target}.
   * Transfer attended tworzy nowe połączenie wychodzące do {@code target} (druga noga),
   * a oryginalne połączenie jest wstrzymane – bridge realizowany przez {@link #bridgeCalls}.
   *
   * @throws TelephonyException gdy sesja nie jest aktywna, brak numeru telefonu Twilio lub błąd API
   */
  @Override
  public CallSession transferCall(String callId, String target, TransferType transferType) {
    CallSession session = requireSession(callId);

    if (session.getStatus() != CallSession.CallStatus.ACTIVE
        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
      throw new TelephonyException(callId,
          "Przekazanie możliwe tylko dla połączenia ACTIVE lub ON_HOLD. Aktualny status: "
              + session.getStatus());
    }

    log.info("[TwilioAdapter] Transfer: callId={}, target={}, type={}", callId, target, transferType);

    if (transferType == TransferType.BLIND) {
      return executeBlindTransfer(callId, target, session);
    }
    else {
      return executeAttendedTransfer(callId, target, session);
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>Dla {@link TransferTargetType#PHONE} deleguje do {@link #transferCall}.
   *
   * <p>Dla {@link TransferTargetType#AGENT}:
   * <ul>
   *   <li>Pobiera agenta po {@code request.agentId()} z {@link UserService}.</li>
   *   <li>Ustala cel Twilio przez {@link AgentVoiceAddressResolver} (Twilio Client SDK), tak samo jak
   *       {@link #dialAgentIntoConference}; brak celu (MOBILE bez żywego urządzenia) = {@link NoDialTargetException}
   *       (przed jakąkolwiek zmianą, dla BLIND i ATTENDED).</li>
   *   <li>Deleguje do {@link #transferCall} – obsługuje BLIND i ATTENDED.</li>
   * </ul>
   *
   * <p>Dla {@link TransferTargetType#QUEUE} (tylko BLIND – walidacja w {@link TransferRequest#validate()}):
   * <ul>
   *   <li>Pobiera kolejkę po {@code request.queueId()} z {@link QueueService}.</li>
   *   <li>Redirectuje bieżące połączenie klienta przez TwiML {@code <Conference>}
   *       z nową nazwą konferencji ({@code contact-{newContactId}}), analogicznie do
   *       {@code IvrEngineService.buildWaitInConferenceTwiml}.</li>
   *   <li>Publikuje event transferu.</li>
   * </ul>
   *
   * @throws TelephonyException gdy agent/kolejka nie istnieje, sesja jest w złym stanie
   *                            lub Twilio API zwróci błąd
   */
  @Override
  public CallSession initiateTransfer(String callId, TransferRequest request) {
    request.validate();
    return switch (request.targetType()) {
      case PHONE -> transferCall(callId, request.phoneNumber(), request.transferType());
      case AGENT -> transferToAgent(callId, request);
      case QUEUE -> transferToQueue(callId, request);
    };
  }

  /**
   * Transfer do agenta.
   *
   * <p>Dla {@link TransferType#BLIND} używa konferencji (analogicznie do transferu do kolejki):
   * klient trafia do nowej konferencji Twilio {@code contact-{newContactId}}, a backend
   * publikuje {@link DirectAgentAssignmentMessage} do RabbitMQ, by RoutingService
   * przypisał agenta – co wywoła {@code dialAgentIntoConference()} i powiadomi softphone.
   *
   * <p>Dla {@link TransferType#ATTENDED} używa dotychczasowej ścieżki przez Twilio Client SDK.
   */
  private CallSession transferToAgent(String callId, TransferRequest request) {
    UUID tenantId = TenantContext.getTenantId();
    UUID agentId = request.agentId();

    // Weryfikacja agenta – musi należeć do tego samego tenanta
    AppUser agent = userService
        .findAgentByIdAndTenantId(agentId, tenantId)
        .orElseThrow(() -> new TelephonyException(callId,
            "Agent nie istnieje lub należy do innego tenanta: agentId=" + agentId));

    log.info("[TwilioAdapter] Transfer do agenta: callId={}, agentId={}, agent={} {}, type={}",
        callId, agentId, agent.getFirstName(), agent.getLastName(), request.transferType());

    // BE-355 (M2): the target BEFORE anything touches the customer (BLIND redirects the customer to a new conference
    // and only then routing dials the agent); the same refusal for BLIND and ATTENDED
    AgentVoiceAddress address = resolveAgentAddress(tenantId, agentId).orElseThrow(() -> {
      log.warn("[TwilioAdapter] Transfer odrzucony - agent bez celu dzwonienia (kanał MOBILE bez żywego "
          + "urządzenia): callId={}, agentId={}", callId, agentId);
      repairStaleVoiceEndpoint(callId, tenantId, agentId);
      return new NoDialTargetException(callId, agentId);
    });
    // BE-356 (S-C): ringing a TRANSFERRED call on a phone is not built yet (BE-362/BE-417); refused before the customer
    // is moved, for BLIND and ATTENDED alike
    if (address.channel() == VoiceEndpoint.MOBILE) {
      log.info("[TwilioAdapter] Transfer odrzucony - agent na kanale MOBILE: callId={}, agentId={}", callId, agentId);
      throw new TransferToMobileUnsupportedException(callId, agentId);
    }

    if (request.transferType() == TransferType.BLIND) {
      return transferToAgentViaConference(callId, agentId, agent, tenantId);
    }

    // ATTENDED – istniejące zachowanie przez Twilio Client SDK; adres wyłącznie z resolvera (BE-355)
    return transferCall(callId, address.dialTarget(), request.transferType());
  }

  /**
   * Blind transfer do konkretnego agenta przez Twilio Conference.
   *
   * <p>Klient trafia do nowej konferencji {@code contact-{newContactId}} (analogicznie do
   * transferu do kolejki). Backend publikuje {@link DirectAgentAssignmentMessage}, którą
   * RoutingService konsumuje i wywołuje {@code ContactService.assignAgent()} – to uruchamia
   * {@code dialAgentIntoConference()} i wysyła {@code CONTACT_ASSIGNED} WebSocket event
   * do softphone'u docelowego agenta.
   */
  private CallSession transferToAgentViaConference(String callId, UUID targetAgentId,
                                                    AppUser agent, UUID tenantId) {
    CallSession session = requireSession(callId);

    if (session.getStatus() != CallSession.CallStatus.ACTIVE
        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
      throw new TelephonyException(callId,
          "Transfer do agenta możliwy tylko dla połączenia ACTIVE lub ON_HOLD. Status: "
              + session.getStatus());
    }

    UUID newContactId = UUID.randomUUID();
    String newConferenceName = "contact-" + newContactId;

    log.info("[TwilioAdapter] Transfer do agenta via conference: callId={}, targetAgentId={}, newContactId={}",
        callId, targetAgentId, newContactId);

    // Buduj TwiML analogicznie do transferToQueue() – bez queueId w waitUrl
    String rawBase = buildRawWebhookBaseUrl(tenantId);
    String conferenceStatusCallbackUrl = rawBase != null
        ? rawBase + "/conference?tenantId=" + tenantId
        : null;
    String recordingCallbackUrl = rawBase != null
        ? rawBase + "/recording?tenantId=" + tenantId
        : null;
    String waitUrl = appBaseUrl + "/api/telephony/hold-music";

    StringBuilder conferenceAttrs = new StringBuilder();
    conferenceAttrs.append("startConferenceOnEnter=\"false\"");
    conferenceAttrs.append(" endConferenceOnExit=\"true\"");
    if (twilioProperties.isRecordingEnabled() && recordingCallbackUrl != null) {
      conferenceAttrs.append(" record=\"record-from-start\"");
      conferenceAttrs.append(" recordingStatusCallback=\"").append(recordingCallbackUrl).append("\"");
      conferenceAttrs.append(" recordingStatusCallbackMethod=\"POST\"");
    }
    if (conferenceStatusCallbackUrl != null) {
      conferenceAttrs.append(" statusCallback=\"").append(conferenceStatusCallbackUrl).append("\"");
      conferenceAttrs.append(" statusCallbackEvent=\"end\"");
      conferenceAttrs.append(" statusCallbackMethod=\"POST\"");
    }
    conferenceAttrs.append(" waitUrl=\"").append(waitUrl).append("\"");
    conferenceAttrs.append(" waitMethod=\"GET\"");

    String conferenceTwiml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<Response>"
        + "<Say language=\"pl-PL\">Przekazuję do agenta, proszę czekać.</Say>"
        + "<Dial>"
        + "<Conference " + conferenceAttrs + ">"
        + newConferenceName
        + "</Conference>"
        + "</Dial>"
        + "</Response>";

    // Przekieruj klienta do nowej konferencji.
    // Po łańcuchu attended transferów session.getCallId() wskazuje na SID nogi konsultacyjnej,
    // a nie na połączenie klienta. customerCallSid jest propagowany przez bridgeCalls() i zawsze
    // przechowuje oryginalny SID klienta. Fallback na callId dla pierwszego blind transferu
    // (bez wcześniejszych attended), gdy customerCallSid jest null.
    String twilioCallSid = session.getCustomerCallSid() != null
        ? session.getCustomerCallSid()
        : session.getCallId();
    try {
      Call.updater(twilioCallSid)
          .setTwiml(new Twiml(conferenceTwiml))
          .update(resolveRestClient(tenantId));
    } catch (ApiException e) {
      log.error("[TwilioAdapter] Błąd Twilio API przy transfer do agenta via conference: " +
          "callId={}, twilioCallSid={}, targetAgentId={}, code={}, msg={}",
          callId, twilioCallSid, targetAgentId, e.getCode(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wykonać transferu do agenta: " + TwilioErrors.describe(e), e);
    }

    Instant now = Instant.now();

    // Oznacz oryginalny kontakt jako TRANSFERRED
    UUID originalContactId = session.getContactId();
    if (originalContactId != null) {
      try {
        contactService.updateContactStatusOnTelephonyEvent(originalContactId, tenantId, "TRANSFERRED", now);
        log.info("[TwilioAdapter] Oryginalny kontakt oznaczony jako TRANSFERRED (agent via conf): " +
            "contactId={}", originalContactId);
      } catch (Exception e) {
        log.error("[TwilioAdapter] Błąd aktualizacji statusu TRANSFERRED: contactId={}, error={}",
            originalContactId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      }
    }

    // Pobierz queueId/queueName z oryginalnego kontaktu — nowy kontakt powinien dziedziczyć kolejkę
    UUID originalQueueId = null;
    String originalQueueName = null;
    if (originalContactId != null) {
      try {
        var origOpt = contactService.findContactEntity(originalContactId, tenantId);
        if (origOpt.isPresent()) {
          UUID qId = origOpt.get().getQueueId();
          if (qId != null) {
            originalQueueId = qId;
            originalQueueName = queueService.findQueueEntity(qId, tenantId)
                .map(q -> q.getName()).orElse(null);
          }
        }
      } catch (Exception e) {
        log.warn("[TwilioAdapter] Nie udało się pobrać kolejki oryginalnego kontaktu: {}", TwilioErrors.describe(e));
      }
    }

    // Zaktualizuj sesję Redis:
    // - gdy customerCallSid jest znany (łańcuch attended transferów), aktualizujemy sesję
    //   KLIENTA (oryginalny callSid), a nie nogi konsultacyjnej. Nogę konsultacyjną oznaczamy
    //   jako zakończoną (endedAt), by jej webhook "completed" nie nadpisał statusu nowego kontaktu.
    // - gdy customerCallSid == null, jesteśmy na pierwszym transferze – session IS sesją klienta.
    CallSession transferred;
    if (session.getCustomerCallSid() != null) {
      CallSession customerSession = loadSessionFromRedis(session.getCustomerCallSid());
      if (customerSession != null) {
        transferred = customerSession
            .withStatus(CallSession.CallStatus.TRANSFERRED)
            .withContactId(newContactId)
            .withAgentId(null)
            .withAgentCallSid(null)
            .withAnsweredAt(null)
            .withEndedAt(null);
      } else {
        log.warn("[TwilioAdapter] Nie znaleziono sesji klienta w Redis (customerCallSid={}), " +
                 "tworzę minimalną sesję: newContactId={}", session.getCustomerCallSid(), newContactId);
        transferred = CallSession.builder()
            .callId(session.getCustomerCallSid())
            .tenantId(tenantId)
            .from(session.getFrom())
            .to(session.getTo())
            .direction("INBOUND")
            .status(CallSession.CallStatus.TRANSFERRED)
            .contactId(newContactId)
            .customerCallSid(session.getCustomerCallSid())
            .startedAt(Instant.now())
            .build();
      }
      saveSession(transferred);
      // Oznacz starą nogę konsultacyjną jako zakończoną — jej webhook "completed" nie będzie
      // aktualizował statusu nowego kontaktu (handleWebhookStatusUpdate pomija update gdy endedAt != null).
      // Pomijamy gdy callId == customerCallSid (brak osobnej nogi konsultacyjnej – sesja IS sesją klienta):
      // saveSession(transferred) wyżej już zaktualizował właściwy klucz Redis.
      if (!session.getCallId().equals(session.getCustomerCallSid())) {
        saveSession(session.withStatus(CallSession.CallStatus.TRANSFERRED)
            .withEndedAt(Instant.now()));
      }
    } else {
      transferred = session
          .withStatus(CallSession.CallStatus.TRANSFERRED)
          .withContactId(newContactId)
          .withAgentId(null)
          .withAgentCallSid(null)
          .withAnsweredAt(null)
          .withEndedAt(null);
      saveSession(transferred);
    }

    // Utwórz nowy rekord Contact w DB
    final UUID finalQueueId = originalQueueId;
    final String finalQueueName = originalQueueName;
    try {
      // Numer klienta: dla OUTBOUND klient jest w session.getTo() (firma dzwoniła do klienta),
      // dla INBOUND klient jest w session.getFrom() (klient dzwonił do firmy).
      String customerAddress = "OUTBOUND".equals(session.getDirection())
          ? session.getTo()
          : session.getFrom();
      // Zachowaj direction z oryginalnej sesji (OUTBOUND pozostaje OUTBOUND po transferze).
      String contactDirection = session.getDirection() != null ? session.getDirection() : "INBOUND";
      Contact newContact = Contact.builder()
          .contactId(newContactId)
          .tenantId(tenantId)
          .channel("PHONE")
          .direction(contactDirection)
          // BE-159 review: inserted already ASSIGNED to the target agent - a QUEUED row would be visible to
          // routing passes (retryQueuedContacts) until the direct-assignment message is consumed, which could
          // hand the customer's contact to a different agent.
          .status("ASSIGNED")
          .agentId(targetAgentId)
          .assignedAt(now)
          .queueId(finalQueueId)
          .remoteAddress(customerAddress)
          .transferredFromContactId(originalContactId)
          .queuedAt(now)
          .startedAt(now)
          .updatedAt(now)
          .channelMetadata(new HashMap<>(java.util.Map.<String, Object>of("sip_call_id", twilioCallSid)))
          .build();
      contactService.insertContact(newContact);
      // Nie otwieramy etapu QUEUE dla direct transfer do agenta — klient trafia bezpośrednio
      // do agenta, nie przechodzi przez kolejkę. RoutingService.onDirectAgentAssignment()
      // wywołuje closeQueue() tylko gdy etap QUEUE jest otwarty; bez openQueue() nie powstaje
      // wpis QUEUE 0s w timeline.
      log.info("[TwilioAdapter] Nowy kontakt po transferze do agenta utworzony: " +
          "newContactId={}, targetAgentId={}, queueId={}, direction={}", newContactId, targetAgentId, finalQueueId, contactDirection);
    } catch (Exception e) {
      log.error("[TwilioAdapter] Błąd tworzenia nowego kontaktu po transferze do agenta: " +
          "newContactId={}, error={}", newContactId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }

    // Opublikuj wiadomość dla RoutingService aby przypisał konkretnego agenta
    try {
      String agentFullName = agent.getFirstName() + " " + agent.getLastName();
      DirectAgentAssignmentMessage msg = new DirectAgentAssignmentMessage(
          newContactId, targetAgentId, tenantId, agentFullName, finalQueueId, finalQueueName);
      rabbitTemplate.convertAndSend(
          RabbitMQConfig.EXCHANGE_EVENTS, RabbitMQConfig.RK_AGENT_DIRECT_ASSIGNMENT, msg);
      log.info("[TwilioAdapter] Opublikowano DirectAgentAssignment: newContactId={}, targetAgentId={}",
          newContactId, targetAgentId);
    } catch (Exception e) {
      log.error("[TwilioAdapter] Błąd publikacji DirectAgentAssignment: error={}", TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }

    eventPublisher.publishTransferred(
        callId, tenantId, session.getAgentId(),
        session.getFrom(), session.getTo(),
        "agent:" + targetAgentId, TransferType.BLIND.name()
    );

    return transferred;
  }

  /**
   * Blind transfer do kolejki przez redirect TwiML z {@code <Conference>}.
   *
   * <p>Klient zostaje przekierowany do nowej konferencji Twilio o nazwie
   * {@code contact-{newContactId}}, która obsługuje oczekiwanie na agenta z danej kolejki.
   * Format TwiML identyczny jak {@code IvrEngineService.buildWaitInConferenceTwiml}.
   *
   * <p>Nowy {@code contactId} jest generowany deterministycznie jako losowy UUID,
   * ponieważ oryginalny kontakt przechodzi w stan TRANSFERRED i nie może być
   * ponownie użyty dla nowego oczekiwania w kolejce.
   */
  private CallSession transferToQueue(String callId, TransferRequest request) {
    CallSession session = requireSession(callId);

    if (session.getStatus() != CallSession.CallStatus.ACTIVE
        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
      throw new TelephonyException(callId,
          "Transfer do kolejki możliwy tylko dla połączenia ACTIVE lub ON_HOLD. Status: "
              + session.getStatus());
    }

    UUID tenantId = session.getTenantId();
    UUID queueId = request.queueId();

    // Weryfikacja kolejki – musi należeć do tego samego tenanta
    Queue queue = queueService
        .findQueueEntity(queueId, tenantId)
        .orElseThrow(() -> new TelephonyException(callId,
            "Kolejka nie istnieje lub należy do innego tenanta: queueId=" + queueId));

    if (!queue.isActive()) {
      throw new TelephonyException(callId,
          "Nie można transferować do nieaktywnej kolejki: queueId=" + queueId
              + ", queue=" + queue.getName());
    }

    // Nowy contactId dla oczekiwania w kolejce po transferze
    UUID newContactId = UUID.randomUUID();
    String newConferenceName = "contact-" + newContactId;

    log.info("[TwilioAdapter] Transfer do kolejki: callId={}, queueId={}, queueName={}, newContactId={}",
        callId, queueId, queue.getName(), newContactId);

    // Buduj TwiML analogicznie do IvrEngineService.buildWaitInConferenceTwiml
    String rawBase = buildRawWebhookBaseUrl(tenantId);
    String conferenceStatusCallbackUrl = rawBase != null
        ? rawBase + "/conference?tenantId=" + tenantId
        : null;
    String recordingCallbackUrl = rawBase != null
        ? rawBase + "/recording?tenantId=" + tenantId
        : null;
    String waitUrl = appBaseUrl + "/api/telephony/hold-music?queueId=" + queueId;

    StringBuilder conferenceAttrs = new StringBuilder();
    conferenceAttrs.append("startConferenceOnEnter=\"false\"");
    conferenceAttrs.append(" endConferenceOnExit=\"true\"");
    if (twilioProperties.isRecordingEnabled() && recordingCallbackUrl != null) {
      conferenceAttrs.append(" record=\"record-from-start\"");
      conferenceAttrs.append(" recordingStatusCallback=\"").append(recordingCallbackUrl).append("\"");
      conferenceAttrs.append(" recordingStatusCallbackMethod=\"POST\"");
    }
    if (conferenceStatusCallbackUrl != null) {
      conferenceAttrs.append(" statusCallback=\"").append(conferenceStatusCallbackUrl).append("\"");
      conferenceAttrs.append(" statusCallbackEvent=\"end\"");
      conferenceAttrs.append(" statusCallbackMethod=\"POST\"");
    }
    conferenceAttrs.append(" waitUrl=\"").append(waitUrl).append("\"");
    conferenceAttrs.append(" waitMethod=\"GET\"");

    String queueTwiml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<Response>"
        + "<Say language=\"pl-PL\">Przekazuję do kolejki, proszę czekać.</Say>"
        + "<Dial>"
        + "<Conference " + conferenceAttrs + ">"
        + newConferenceName
        + "</Conference>"
        + "</Dial>"
        + "</Response>";

    // Po łańcuchu attended transferów session.getCallId() wskazuje na SID nogi konsultacyjnej,
    // a nie na połączenie klienta. Użyj customerCallSid jeśli dostępny (propagowany przez bridgeCalls()).
    String twilioCallSid = session.getCustomerCallSid() != null
        ? session.getCustomerCallSid()
        : session.getCallId();
    try {
      Call.updater(twilioCallSid)
          .setTwiml(new Twiml(queueTwiml))
          .update(resolveRestClient(tenantId));
    } catch (ApiException e) {
      log.error("[TwilioAdapter] Błąd Twilio API przy transfer do kolejki: callId={}, twilioCallSid={}, queueId={}, code={}, msg={}",
          callId, twilioCallSid, queueId, e.getCode(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wykonać transferu do kolejki przez Twilio: " + TwilioErrors.describe(e), e);
    }

    Instant now = Instant.now();

    // Fix #3: Oznacz oryginalny kontakt jako TRANSFERRED w DB zanim nadejdzie
    // conference-end callback (który w przeciwnym razie ustawiłby go na ABANDONED).
    UUID originalContactId = session.getContactId();
    if (originalContactId != null) {
      try {
        contactService.updateContactStatusOnTelephonyEvent(
            originalContactId, tenantId, "TRANSFERRED", now);
        log.info("[TwilioAdapter] Oryginalny kontakt oznaczony jako TRANSFERRED: contactId={}", originalContactId);
      } catch (Exception e) {
        log.error("[TwilioAdapter] Błąd przy aktualizacji statusu oryginalnego kontaktu na TRANSFERRED: " +
                  "contactId={}, error={}", originalContactId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
        // Nie przerywamy – transfer do Twilio już się powiódł
      }
    }

    // Zaktualizuj sesję Redis (ten sam wzorzec co transferToAgentViaConference):
    // - gdy customerCallSid jest znany (łańcuch attended transferów), aktualizujemy sesję
    //   KLIENTA (oryginalny callSid), a nie nogi konsultacyjnej. Nogę konsultacyjną oznaczamy
    //   jako zakończoną (endedAt), by jej webhook "completed" nie nadpisał statusu nowego kontaktu.
    // - gdy customerCallSid == null, jesteśmy na pierwszym transferze – session IS sesją klienta.
    CallSession transferred;
    if (session.getCustomerCallSid() != null) {
      CallSession customerSession = loadSessionFromRedis(session.getCustomerCallSid());
      if (customerSession != null) {
        transferred = customerSession
            .withStatus(CallSession.CallStatus.TRANSFERRED)
            .withContactId(newContactId)
            .withAgentId(null)
            .withAgentCallSid(null)
            .withAnsweredAt(null)
            .withEndedAt(null);
      } else {
        log.warn("[TwilioAdapter] Nie znaleziono sesji klienta w Redis (customerCallSid={}), " +
                 "tworzę minimalną sesję: newContactId={}", session.getCustomerCallSid(), newContactId);
        transferred = CallSession.builder()
            .callId(session.getCustomerCallSid())
            .tenantId(tenantId)
            .from(session.getFrom())
            .to(session.getTo())
            .direction("INBOUND")
            .status(CallSession.CallStatus.TRANSFERRED)
            .contactId(newContactId)
            .customerCallSid(session.getCustomerCallSid())
            .startedAt(Instant.now())
            .build();
      }
      saveSession(transferred);
      // Oznacz starą nogę konsultacyjną jako zakończoną — jej webhook "completed" nie będzie
      // aktualizował statusu nowego kontaktu (handleWebhookStatusUpdate pomija update gdy endedAt != null).
      // Pomijamy gdy callId == customerCallSid (brak osobnej nogi konsultacyjnej – sesja IS sesją klienta):
      // saveSession(transferred) wyżej już zaktualizował właściwy klucz Redis.
      if (!session.getCallId().equals(session.getCustomerCallSid())) {
        saveSession(session.withStatus(CallSession.CallStatus.TRANSFERRED)
            .withEndedAt(Instant.now()));
      }
    } else {
      transferred = session
          .withStatus(CallSession.CallStatus.TRANSFERRED)
          .withContactId(newContactId)
          .withAgentId(null)
          .withAgentCallSid(null)
          .withAnsweredAt(null)
          .withEndedAt(null);
      saveSession(transferred);
    }

    // Fix #1a: Utwórz nowy rekord Contact w DB dla nowego contactId.
    // Bez niego RoutingService nie znajdzie kontaktu i żaden agent nie odbierze połączenia.
    try {
      // Numer klienta: dla OUTBOUND klient jest w session.getTo() (firma dzwoniła do klienta),
      // dla INBOUND klient jest w session.getFrom() (klient dzwonił do firmy).
      String customerAddress = "OUTBOUND".equals(session.getDirection())
          ? session.getTo()
          : session.getFrom();
      // Zachowaj direction z oryginalnej sesji (OUTBOUND pozostaje OUTBOUND po transferze kolejkowym).
      String contactDirection = session.getDirection() != null ? session.getDirection() : "INBOUND";
      Contact newContact = Contact.builder()
          .contactId(newContactId)
          .tenantId(tenantId)
          .channel("PHONE")
          .direction(contactDirection)
          .status("QUEUED")
          .queueId(queueId)
          .remoteAddress(customerAddress)
          .queuedAt(now)
          .startedAt(now)
          .updatedAt(now)
          .channelMetadata(new HashMap<>(java.util.Map.<String, Object>of("sip_call_id", twilioCallSid)))
          .transferredFromContactId(originalContactId)
          .build();
      contactService.insertContact(newContact);
      log.info("[TwilioAdapter] Nowy kontakt po transferze kolejkowym utworzony: newContactId={}, queueId={}, direction={}",
          newContactId, queueId, contactDirection);
      contactEventService.openQueue(newContactId, tenantId, queueId, queue.getName(), now);
    } catch (Exception e) {
      log.error("[TwilioAdapter] Błąd przy tworzeniu nowego kontaktu po transferze: " +
                "newContactId={}, queueId={}, error={}", newContactId, queueId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      // Nie przerywamy – klient jest już w nowej konferencji; routing ponowi próbę po zmianie statusu agenta
    }

    // Fix #1b: Opublikuj event contact.queued żeby RoutingService natychmiast przydzielił agenta.
    try {
      ContactQueuedMessage routingMessage = new ContactQueuedMessage(newContactId, queueId, tenantId);
      rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, RabbitMQConfig.RK_CONTACT_QUEUED, routingMessage);
      log.info("[TwilioAdapter] Event contact.queued opublikowany po transferze kolejkowym: " +
               "newContactId={}, queueId={}", newContactId, queueId);
    } catch (Exception e) {
      log.error("[TwilioAdapter] Błąd publikacji eventu contact.queued po transferze: " +
                "newContactId={}, queueId={}, error={}", newContactId, queueId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      // Nie przerywamy – RoutingService ponowi próbę po zmianie statusu agenta (fallback)
    }

    log.info("[TwilioAdapter] Transfer do kolejki wykonany: callId={}, queueId={}, queueName={}, newContactId={}",
        callId, queueId, queue.getName(), newContactId);

    eventPublisher.publishTransferred(
        callId, tenantId, session.getAgentId(),
        session.getFrom(), session.getTo(),
        "queue:" + queueId, TransferType.BLIND.name()
    );

    return transferred;
  }

  /**
   * {@inheritDoc}
   *
   * <p>Bridge (Wariant A): przekierowuje Agent2 i klienta do nowej konferencji {@code contact-{newContactId}}.
   * Klient ma w starej konferencji {@code endConferenceOnExit=true}, więc jego przekierowanie jest punktem bez
   * powrotu (stara konferencja kończy się razem z nogą Agent1).
   *
   * <p>Obsługa błędów (BE-466):
   * <ol>
   *   <li>Kontakt oznaczany jako TRANSFERRED przed redirectami (REQUIRES_NEW, ochrona przed callbackiem
   *       conference-end); każda ścieżka błędu przywraca poprzedni status (albo COMPLETED, gdy klient
   *       się rozłączył).</li>
   *   <li>Błąd redirectu Agent2: powrót Agent2 do konferencji konsultacyjnej, gdy redirect mógł zadziałać.</li>
   *   <li>Błąd redirectu klienta: przy wyniku niepewnym sprawdzany jest udział klienta w konferencjach.
   *       Klient w nowej = sukces; w starej = powrót Agent2; nie do ustalenia = żadna noga nie jest ruszana.
   *       Klient nigdy nie jest przekierowywany z powrotem (zakończyłoby to jego bieżącą konferencję).</li>
   *   <li>Po przekierowaniu klienta żaden błąd nie jest propagowany.</li>
   * </ol>
   * Ślad próby w Redis pozwala ponowieniu wykryć, że klient już jest w nowej konferencji ({@code newContactId}
   * musi być wtedy ten sam dla tej samej pary nóg).
   *
   * @throws TelephonyException        gdy bridge nie został wykonany
   * @throws CallStateUnknownException gdy Twilio nie dało odpowiedzi
   */
  @Override
  public void bridgeCalls(String callId1, String callId2, UUID newContactId) {
    CallSession session1 = requireSession(callId1);
    CallSession session2 = requireSession(callId2);

    validateBridgeable(session1);
    validateBridgeable(session2);

    UUID tenantId = session1.getTenantId();
    // One attempt with short timeouts: the request holds a lock and somebody is waiting for it
    TwilioRestClient client = resolveLiveCallClient(tenantId);

    log.info("[TwilioAdapter] Bridge (Wariant A): callId1={}, callId2={}, newContactId={}",
        callId1, callId2, newContactId);

    String customerCallSid = resolveBridgeCustomerSid(callId1, session1);
    String agent2CallSid = session2.getCallId();
    String newConferenceName = "contact-" + newContactId;
    String oldConferenceName = session2.getConferenceName() != null
        ? session2.getConferenceName()
        : "contact-" + session1.getContactId();
    String newConferenceTwiml = bridgeConferenceTwiml(tenantId, newConferenceName);

    // A previous attempt got as far as the customer redirect: find out where the customer is before touching a leg
    boolean customerAlreadyMoved = false;
    if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(BRIDGE_ATTEMPT_PREFIX + agent2CallSid))) {
      ParticipantLocation location = locate(client, customerCallSid, newConferenceName, oldConferenceName);
      if (location == ParticipantLocation.UNKNOWN) {
        if (!isCallLive(tenantId, customerCallSid)) {
          throw new TelephonyException(callId1, "Rozmowa z klientem już się zakończyła");
        }
        throw new CallStateUnknownException(callId1,
            "Nie można ustalić, gdzie jest klient po poprzedniej próbie przekazania", null);
      }
      customerAlreadyMoved = location == ParticipantLocation.NEW_CONFERENCE;
    }

    Instant now = Instant.now();
    TransferMark mark = markTransferPending(callId1, session1.getContactId(), tenantId, customerCallSid, now);

    if (customerAlreadyMoved) {
      ensureAgent2Moved(client, callId1, agent2CallSid, newConferenceName, newConferenceTwiml, mark);
    } else {
      moveLegs(client, session1.getCallId(), tenantId, customerCallSid, agent2CallSid,
          oldConferenceName, newConferenceName, newConferenceTwiml, mark);
    }

    // ---- Point of no return: the customer is in the new conference, nothing below may fail the request ----
    completeBridge(client, callId1, session1, session2, newContactId, newConferenceName, customerCallSid, now);
  }

  /**
   * BE-466: after a bridge with an unknown outcome the customer may sit in the new conference with the consulted
   * party; ending the original leg (the customer's) or the consultation leg would hang them up. Retrying the
   * bridge settles it.
   */
  @Override
  public void requireCustomerNotHandedOver(String callId) {
    // a contact without sip_call_id arrives here as its UUID, while the notes are keyed by the session's leg
    String legId = loadSessionFromRedis(callId) != null
        ? callId
        : Objects.requireNonNullElse(
            stringRedisTemplate.opsForValue().get(CONTACT_SESSION_INDEX_PREFIX + callId), callId);
    String consultationCallId = Boolean.TRUE.equals(stringRedisTemplate.hasKey(BRIDGE_ATTEMPT_PREFIX + legId))
        ? legId
        : stringRedisTemplate.opsForValue().get(BRIDGE_ATTEMPT_BY_CALL_PREFIX + legId);
    if (consultationCallId == null) {
      return;
    }
    CallSession consultation = loadSessionFromRedis(consultationCallId);
    if (consultation != null && !isCustomerStillWithInitiator(consultation)) {
      throw new CallStateUnknownException(callId,
          "Nie można rozłączyć: klient mógł już zostać przekazany. Ponów przekazanie.", null);
    }
  }

  /** True when the customer is confirmed in the original conference, or has hung up. */
  private boolean isCustomerStillWithInitiator(CallSession consultation) {
    String customerCallSid = consultation.getCustomerCallSid() != null
        ? consultation.getCustomerCallSid()
        : bridgeAttemptNote(consultation.getCallId())[0];
    UUID tenantId = consultation.getTenantId();
    if (customerCallSid == null || isCustomerGone(tenantId, customerCallSid)) {
      return true;
    }
    String conferenceName = consultation.getConferenceName() != null
        ? consultation.getConferenceName()
        : "contact-" + consultation.getContactId();
    return isInConferenceSafely(tenantId, conferenceName, customerCallSid);
  }

  /** {customer leg, original leg} of the note, nulls when there is none. */
  private String[] bridgeAttemptNote(String consultationCallId) {
    String note = stringRedisTemplate.opsForValue().get(BRIDGE_ATTEMPT_PREFIX + consultationCallId);
    int separator = note != null ? note.indexOf('|') : -1;
    return separator < 0
        ? new String[] {null, null}
        : new String[] {note.substring(0, separator), note.substring(separator + 1)};
  }

  /** A cancelled consultation leaves no stale notes, once the customer is known not to have moved. */
  private void clearSettledBridgeAttempt(CallSession consultation) {
    try {
      String originalCallId = bridgeAttemptNote(consultation.getCallId())[1];
      if (originalCallId != null && isCustomerStillWithInitiator(consultation)) {
        clearBridgeAttempt(originalCallId, consultation.getCallId());
      }
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie usunięto śladu próby przekazania: callSid={}, msg={}",
          consultation.getCallId(), TwilioErrors.describe(e));
    }
  }

  private boolean isInConferenceSafely(UUID tenantId, String conferenceName, String callSid) {
    try {
      return isParticipant(resolveLiveCallClient(tenantId), conferenceName, callSid);
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Nie można sprawdzić udziału w konferencji: callSid={}, msg={}",
          callSid, TwilioErrors.describe(e));
      return false;
    }
  }

  /** Written before the customer redirect; value = {@code customerLeg|originalLeg}. */
  private void markBridgeAttempt(String originalCallId, String consultationCallId, String customerCallSid) {
    stringRedisTemplate.opsForValue().set(
        BRIDGE_ATTEMPT_PREFIX + consultationCallId, customerCallSid + "|" + originalCallId,
        RedisConfig.TTL_CALL_SESSION);
    stringRedisTemplate.opsForValue().set(
        BRIDGE_ATTEMPT_BY_CALL_PREFIX + originalCallId, consultationCallId, RedisConfig.TTL_CALL_SESSION);
  }

  private void clearBridgeAttempt(String originalCallId, String consultationCallId) {
    stringRedisTemplate.delete(BRIDGE_ATTEMPT_PREFIX + consultationCallId);
    stringRedisTemplate.delete(BRIDGE_ATTEMPT_BY_CALL_PREFIX + originalCallId);
  }

  private String resolveBridgeCustomerSid(String callId1, CallSession session1) {
    if (session1.getCustomerCallSid() != null) {
      return session1.getCustomerCallSid();
    }
    // Sessions without customerCallSid: for INBOUND and OUTBOUND the session callId is the customer's leg
    if ("INBOUND".equals(session1.getDirection()) || session1.getDirection() == null
        || "OUTBOUND".equals(session1.getDirection())) {
      log.warn("[TwilioAdapter] Bridge: brak customerCallSid w sesji1 - używam callId: callId1={}, direction={}",
          callId1, session1.getDirection());
      return session1.getCallId();
    }
    throw new TelephonyException(callId1,
        "Brak customerCallSid w sesji – nie można przekierować klienta do nowej konferencji. " +
        "callId1=" + callId1 + ", direction=" + session1.getDirection());
  }

  private String bridgeConferenceTwiml(UUID tenantId, String conferenceName) {
    String rawBase = buildRawWebhookBaseUrl(tenantId);
    StringBuilder attrs = new StringBuilder();
    attrs.append("startConferenceOnEnter=\"true\"");
    attrs.append(" endConferenceOnExit=\"true\"");
    if (twilioProperties.isRecordingEnabled() && rawBase != null) {
      attrs.append(" record=\"record-from-start\"");
      attrs.append(" recordingStatusCallback=\"").append(rawBase).append("/recording?tenantId=").append(tenantId)
          .append("\"");
      attrs.append(" recordingStatusCallbackMethod=\"POST\"");
    }
    if (rawBase != null) {
      attrs.append(" statusCallback=\"").append(rawBase).append("/conference?tenantId=").append(tenantId)
          .append("\"");
      attrs.append(" statusCallbackEvent=\"end\"");
      attrs.append(" statusCallbackMethod=\"POST\"");
    }
    attrs.append(" waitUrl=\"").append(appBaseUrl).append("/api/telephony/hold-music\"");
    attrs.append(" waitMethod=\"GET\"");
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<Response><Dial><Conference " + attrs + ">" + conferenceName + "</Conference></Dial></Response>";
  }

  /** TwiML of the consultation leg: joins the customer's conference without starting or ending it. */
  private static String consultationTwiml(String conferenceName) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<Response><Dial>"
        + "<Conference startConferenceOnEnter=\"false\" endConferenceOnExit=\"false\">"
        + conferenceName
        + "</Conference>"
        + "</Dial></Response>";
  }

  private void redirectLeg(TwilioRestClient client, String callSid, String twiml) {
    Call.updater(callSid).setTwiml(new Twiml(twiml)).update(client);
  }

  /** Status of the original contact before it was marked TRANSFERRED; {@code contactId} null = nothing marked. */
  private record TransferMark(UUID contactId, UUID tenantId, String previousStatus, Instant previousEndedAt,
      String customerCallSid) {
  }

  /**
   * Marks the original contact TRANSFERRED in its own transaction BEFORE any redirect: the conference-end
   * callback can arrive on another thread and would otherwise set ABANDONED.
   */
  private TransferMark markTransferPending(String callId, UUID contactId, UUID tenantId, String customerCallSid,
      Instant now) {
    if (contactId == null) {
      return new TransferMark(null, tenantId, null, null, customerCallSid);
    }
    try {
      Optional<Contact> current = contactService.findContactEntity(contactId, tenantId);
      // TRANSFERRED here can only be a leftover of an interrupted attempt
      String previous = current.map(Contact::getStatus).filter(s -> !"TRANSFERRED".equals(s)).orElse("ACTIVE");
      Instant previousEndedAt = "ACTIVE".equals(previous) ? null : current.map(Contact::getEndedAt).orElse(null);
      contactService.markContactTransferPending(contactId, tenantId, now);
      return new TransferMark(contactId, tenantId, previous, previousEndedAt, customerCallSid);
    } catch (RuntimeException e) {
      throw new TelephonyException(callId, "Nie można oznaczyć kontaktu przed przekazaniem: " + TwilioErrors.describe(e), e);
    }
  }

  /**
   * Undoes the mark after a failed bridge. A customer who is gone leaves a COMPLETED contact, not an open one.
   * Gone = Twilio says so, or the customer leg's session is ENDED (its callbacks are skipped while the contact is
   * TRANSFERRED); the session is read again after the restore to cover a hangup in between.
   */
  private void releaseTransferMark(TransferMark mark, boolean customerGone) {
    if (mark.contactId() == null) {
      return;
    }
    boolean gone = customerGone || hasEndedSession(mark.customerCallSid());
    // a final status the contact already had wins over COMPLETED
    boolean complete = gone && OPEN_CONTACT_STATUSES.contains(mark.previousStatus());
    try {
      contactService.releaseContactTransferMark(mark.contactId(), mark.tenantId(),
          complete ? "COMPLETED" : mark.previousStatus(),
          complete ? Instant.now() : mark.previousEndedAt());
      if (!gone && hasEndedSession(mark.customerCallSid())) {
        contactService.updateContactStatusIfNotTerminal(
            mark.contactId(), mark.tenantId(), "COMPLETED", Instant.now());
      }
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Bridge: kontakt został TRANSFERRED mimo nieudanego przekazania: contactId={}, "
          + "error={}", mark.contactId(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  /** ENDED only: a TRANSFERRED session has an endedAt too, but its customer is still talking after a bridge. */
  private boolean hasEndedSession(String callSid) {
    try {
      CallSession session = loadSessionFromRedis(callSid);
      return session != null && session.getStatus() == CallSession.CallStatus.ENDED;
    } catch (RuntimeException e) {
      return false;
    }
  }

  private void moveLegs(TwilioRestClient client, String callId1, UUID tenantId, String customerCallSid,
      String agent2CallSid, String oldConferenceName, String newConferenceName, String newConferenceTwiml,
      TransferMark mark) {
    // Agent2 first: the consultation leg has endConferenceOnExit=false, so leaving does not end the old conference
    try {
      redirectLeg(client, agent2CallSid, newConferenceTwiml);
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Bridge: błąd redirect Agent2: agent2CallSid={}, msg={}",
          agent2CallSid, TwilioErrors.describe(e));
      boolean certain = TwilioErrors.certainlyNotApplied(e);
      if (!certain) {
        restoreAgent2(client, agent2CallSid, oldConferenceName);
      }
      releaseTransferMark(mark, false);
      throw bridgeFailure(callId1, "Nie można przekierować konsultowanego agenta: " + TwilioErrors.describe(e), e, certain);
    }

    try {
      markBridgeAttempt(callId1, agent2CallSid, customerCallSid);
    } catch (RuntimeException e) {
      // nothing was sent for the customer: a certain failure
      restoreAgent2(client, agent2CallSid, oldConferenceName);
      releaseTransferMark(mark, false);
      throw new TelephonyException(callId1, "Nie można zapisać próby przekazania: " + TwilioErrors.describe(e), e);
    }

    try {
      redirectLeg(client, customerCallSid, newConferenceTwiml);
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Bridge: błąd redirect klienta: customerCallSid={}, newConferenceName={}, msg={}",
          customerCallSid, newConferenceName, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      boolean certain = TwilioErrors.certainlyNotApplied(e);
      ParticipantLocation location = certain
          ? ParticipantLocation.OLD_CONFERENCE
          : locate(client, customerCallSid, newConferenceName, oldConferenceName);
      if (location == ParticipantLocation.NEW_CONFERENCE) {
        log.warn("[TwilioAdapter] Bridge: redirect klienta zadziałał mimo błędu: customerCallSid={}",
            customerCallSid);
        return;
      }
      boolean customerGone = isCustomerGone(tenantId, customerCallSid);
      // UNKNOWN with a live customer: they may be in the new conference, moving Agent2 out would hang them up
      if (customerGone || location == ParticipantLocation.OLD_CONFERENCE) {
        restoreAgent2(client, agent2CallSid, oldConferenceName);
      }
      releaseTransferMark(mark, customerGone);
      if (certain || customerGone) {
        bestEffort("attempt note", () -> clearBridgeAttempt(callId1, agent2CallSid));
      }
      throw bridgeFailure(callId1,
          "Nie można przekierować klienta do nowej konferencji: " + TwilioErrors.describe(e), e, certain);
    }
  }

  private static TelephonyException bridgeFailure(String callId, String message, RuntimeException cause,
      boolean certain) {
    return certain
        ? new TelephonyException(callId, message, cause)
        : new CallStateUnknownException(callId, message, cause);
  }

  private void restoreAgent2(TwilioRestClient client, String agent2CallSid, String oldConferenceName) {
    try {
      redirectLeg(client, agent2CallSid, consultationTwiml(oldConferenceName));
      log.info("[TwilioAdapter] Bridge: Agent2 przywrócony do konsultacji: agent2CallSid={}", agent2CallSid);
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Bridge: nie udało się przywrócić Agent2 do konsultacji: agent2CallSid={}, msg={}",
          agent2CallSid, TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  /** The customer is already in the new conference (earlier attempt): make sure Agent2 is there too. */
  private void ensureAgent2Moved(TwilioRestClient client, String callId1, String agent2CallSid,
      String newConferenceName, String newConferenceTwiml, TransferMark mark) {
    try {
      if (!isParticipant(client, newConferenceName, agent2CallSid)) {
        redirectLeg(client, agent2CallSid, newConferenceTwiml);
      }
    } catch (RuntimeException e) {
      releaseTransferMark(mark, false);
      throw bridgeFailure(callId1, "Nie można przekierować konsultowanego agenta: " + TwilioErrors.describe(e), e,
          TwilioErrors.certainlyNotApplied(e));
    }
  }

  private boolean isCustomerGone(UUID tenantId, String customerCallSid) {
    try {
      return !isCallLive(tenantId, customerCallSid);
    } catch (RuntimeException e) {
      return false;
    }
  }

  private enum ParticipantLocation { NEW_CONFERENCE, OLD_CONFERENCE, UNKNOWN }

  /** Where a leg is after a redirect with no answer. Joining takes a moment, hence the repeated look. */
  private ParticipantLocation locate(TwilioRestClient client, String callSid, String newName, String oldName) {
    try {
      for (int attempt = 1; attempt <= BRIDGE_VERIFY_ATTEMPTS; attempt++) {
        if (isParticipant(client, newName, callSid)) {
          return ParticipantLocation.NEW_CONFERENCE;
        }
        if (attempt < BRIDGE_VERIFY_ATTEMPTS && !pause(bridgeVerifyDelayMs)) {
          return ParticipantLocation.UNKNOWN;
        }
      }
      return isParticipant(client, oldName, callSid)
          ? ParticipantLocation.OLD_CONFERENCE
          : ParticipantLocation.UNKNOWN;
    } catch (RuntimeException e) {
      log.warn("[TwilioAdapter] Bridge: nie można sprawdzić udziału w konferencji: callSid={}, msg={}",
          callSid, TwilioErrors.describe(e));
      return ParticipantLocation.UNKNOWN;
    }
  }

  private static boolean pause(long millis) {
    try {
      Thread.sleep(millis);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private boolean isParticipant(TwilioRestClient client, String conferenceName, String callSid) {
    // one page: Twilio keeps at most one conference in progress per friendly name
    for (Conference conference : Conference.reader()
        .setFriendlyName(conferenceName)
        .setStatus(Conference.Status.IN_PROGRESS)
        .setPageSize(LOOKUP_PAGE_SIZE)
        .firstPage(client)
        .getRecords()) {
      try {
        Participant.fetcher(conference.getSid(), callSid).fetch(client);
        return true;
      } catch (ApiException e) {
        if (!TwilioErrors.isNotFound(e)) {
          throw e;
        }
      }
    }
    return false;
  }

  private void completeBridge(TwilioRestClient client, String callId1, CallSession session1, CallSession session2,
      UUID newContactId, String newConferenceName, String customerCallSid, Instant now) {
    UUID tenantId = session1.getTenantId();

    if (session1.getContactId() != null) {
      bestEffort("POST_CONTACT_END", () ->
          contactService.confirmContactTransfer(session1.getContactId(), tenantId, now));
    }

    String agentCallSid1 = session1.getAgentCallSid();
    if (agentCallSid1 != null) {
      try {
        Call.updater(agentCallSid1)
            .setStatus(Call.UpdateStatus.COMPLETED)
            .update(client);
        log.info("[TwilioAdapter] Bridge: noga Agent1 zakończona: agentCallSid1={}", agentCallSid1);
      } catch (RuntimeException e) {
        if (e instanceof ApiException api && TwilioErrors.isNotFound(api)) {
          log.debug("[TwilioAdapter] Bridge: noga Agent1 już zakończona: agentCallSid1={}", agentCallSid1);
        } else {
          log.warn("[TwilioAdapter] Bridge: błąd zakończenia nogi Agent1 (kontynuuję): agentCallSid1={}, msg={}",
              agentCallSid1, TwilioErrors.describe(e));
        }
      }
    } else {
      log.warn("[TwilioAdapter] Bridge: brak agentCallSid w sesji1 – noga Agent1 nie zostanie zakończona. callId1={}",
          callId1);
    }

    // Session2 first: its new contactId is what a retried request recognises the finished bridge by
    bestEffort("session2", () -> {
      saveSession(session2
          .withStatus(CallSession.CallStatus.ACTIVE)
          .withContactId(newContactId)
          .withConferenceName(newConferenceName)
          .withDirection(null)                          // usuń flagę CONSULTATION
          .withCustomerCallSid(customerCallSid));       // zachowaj dla kolejnego bridgeCalls w łańcuchu
      stringRedisTemplate.opsForValue().set(CONTACT_SESSION_INDEX_PREFIX + newContactId,
          session2.getCallId(), RedisConfig.TTL_CALL_SESSION);
      clearBridgeAttempt(session1.getCallId(), session2.getCallId());
    });
    bestEffort("session1", () -> saveSession(session1
        .withStatus(CallSession.CallStatus.TRANSFERRED)
        .withEndedAt(now)));
    bestEffort("CALL_TRANSFERRED", () -> eventPublisher.publishTransferred(
        callId1, tenantId, session1.getAgentId(),
        session1.getFrom(), session1.getTo(),
        session2.getTo(), TransferType.ATTENDED.name()));

    log.info("[TwilioAdapter] Bridge zakończony: callId1={} (TRANSFERRED), callId2={} (ACTIVE), " +
             "newConferenceName={}, customerCallSid={}",
        callId1, session2.getCallId(), newConferenceName, customerCallSid);
  }

  private void bestEffort(String step, Runnable action) {
    try {
      action.run();
    } catch (RuntimeException e) {
      log.error("[TwilioAdapter] Bridge: krok po przekazaniu nieudany (przekazanie obowiązuje): step={}, msg={}",
          step, TwilioErrors.describe(e), TwilioErrors.scrub(e));
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws TelephonyException gdy sesja nie istnieje w lokalnym cache
   */
  @Override
  public CallSession getCallSession(String callId) {
    return requireSession(callId);
  }

  /**
   * {@inheritDoc}
   *
   * <p>No-op od czasu refactoru attended transfer (Wariant A).
   * Aktualizacja sesji Redis i indeksu odwrotnego odbywa się wewnątrz
   * {@link #bridgeCalls(String, String, UUID)} – nie ma potrzeby wywoływać tej metody osobno.
   * Zachowana dla kompatybilności interfejsu.
   */
  @Override
  public void updateSessionContact(String callId, UUID newContactId) {
    log.debug("[TwilioAdapter] updateSessionContact: no-op (sesja aktualizowana przez bridgeCalls). " +
              "callId={}, newContactId={}", callId, newContactId);
  }

  // =========================================================================
  // Metody publiczne dla webhook handlera
  // =========================================================================

  /**
   * Aktualizuje lokalny stan sesji na podstawie statusu odebranego z webhooka Twilio.
   *
   * <p>Wywoływane przez {@code TwilioWebhookController} gdy Twilio wysyła callback
   * o zmianie statusu połączenia (initiated, ringing, answered, completed, failed itp.).
   *
   * @param callSid         Twilio Call SID
   * @param from            numer dzwoniącego
   * @param to              numer docelowy
   * @param callStatus      status połączenia od Twilio (np. "in-progress", "completed")
   * @param tenantId        tenant powiązany z połączeniem (wymagany do publikacji eventu)
   * @param twilioDirection kierunek połączenia od Twilio ("inbound", "outbound-api", "outbound-dial")
   */
  public void handleWebhookStatusUpdate(String callSid, String from, String to,
      String callStatus, UUID tenantId, String twilioDirection) {
    log.info("[TwilioAdapter] Webhook status update: callSid={}, status={}, from={}, to={}, tenant={}, direction={}",
        callSid, callStatus, PhoneMasking.mask(from), PhoneMasking.mask(to), tenantId, twilioDirection);

    CallSession.CallStatus mappedStatus = mapTwilioStatus(callStatus);

    CallSession existing = loadSessionFromRedis(callSid);

    // Połączenie wychodzące gdy:
    // 1) Twilio podaje kierunek outbound-api / outbound-dial w polu Direction, LUB
    // 2) Sesja istniała już w Redis (wstawiona przez initiateCall) – dotychczasowa logika
    boolean isOutbound = "outbound-api".equalsIgnoreCase(twilioDirection)
        || "outbound-dial".equalsIgnoreCase(twilioDirection)
        || existing != null;

    CallEvent.EventType eventType = mapTwilioStatusToEventType(callStatus, isOutbound);

    // Contact of the call, for closing its stages at the end; may be recovered from the DB below.
    UUID endedContactId = existing != null ? existing.getContactId() : null;

    if (existing == null) {
      if (isOutbound) {
        // Twilio wysłał webhook outbound zanim sesja Redis została zarejestrowana.
        // Może się zdarzyć gdy StatusCallback dotrze przed powrotem z Call.creator().
        // NIE tworzymy tu rekordu INBOUND contact — contact OUTBOUND już istnieje lub
        // zostanie zaraz stworzony przez initiateCall(). Próbujemy odtworzyć sesję z DB.
        log.warn("[TwilioAdapter] Outbound webhook bez sesji Redis: callSid={}, status={}, direction={}",
            callSid, callStatus, twilioDirection);
        UUID recoveredContactId = null;
        if (tenantId != null) {
          try {
            recoveredContactId = contactService.findContactIdByCallSid(callSid, tenantId)
                .orElse(null);
          } catch (Exception e) {
            log.warn("[TwilioAdapter] Nie udało się odszukać outbound contactId z DB: callSid={}, error={}",
                callSid, TwilioErrors.describe(e));
          }
        }
        existing = CallSession.builder()
            .callId(callSid)
            .tenantId(tenantId)
            .from(from)
            .to(to)
            .status(mappedStatus)
            .startedAt(Instant.now())
            .contactId(recoveredContactId)
            .direction("OUTBOUND")
            .customerCallSid(callSid)  // for OUTBOUND the customer leg SID == the outbound call SID
            .build();
        saveSession(existing);
        log.info("[TwilioAdapter] Minimalna sesja outbound odtworzona z webhooka: callSid={}, contactId={}, status={}",
            callSid, recoveredContactId, mappedStatus);
      } else {
        // Pierwsze powiadomienie o połączeniu przychodzącym – tworzymy rekord contact w DB
        // i sesję połączenia. contactId z DB jest kluczowy dla frontendu (PATCH /api/contacts/{contactId}/...).
        // Sprawdzamy czy contact nie został już utworzony przez webhook /voice (unikamy duplikatów).
        UUID contactId = contactService.findContactIdByCallSid(callSid, tenantId)
            .orElseGet(() -> persistContact(tenantId, from, to, callSid));
        existing = CallSession.builder()
            .callId(callSid)
            .tenantId(tenantId)
            .from(from)
            .to(to)
            .status(mappedStatus)
            .startedAt(Instant.now())
            .contactId(contactId)
            .build();
        saveSession(existing);
        log.debug("[TwilioAdapter] Nowa sesja z webhooka: callSid={}, contactId={}, status={}",
            callSid, contactId, mappedStatus);

        // Jeśli webhook przyszedł gdy sesja nie istniała w mapie i status jest już końcowy
        // (np. klient rozłączył się przed rejestracją sesji lub callback dotarł po restarcie),
        // zapisujemy ABANDONED – agent nigdy nie odebrał, skoro nie było aktywnej sesji.
        if (mappedStatus == CallSession.CallStatus.ENDED && contactId != null) {
          if (contactService.completeIfHandledByBot(contactId, tenantId, Instant.now())) {
            // BE-341: same line as on the known-session path, the operations guide points to it
            log.info("[TwilioAdapter] Aktualizacja statusu kontaktu na COMPLETED: contactId={}, answeredAt=null",
                contactId);
          } else {
            log.info("[TwilioAdapter] Sesja nieznana – webhook ENDED bez wcześniejszej sesji, " +
                     "zapisuję ABANDONED: callSid={}, contactId={}", callSid, contactId);
            contactService.updateContactStatusIfNotTerminal(
                contactId, tenantId, "ABANDONED", Instant.now());
            contactEventService.closeQueue(contactId, tenantId);
            contactEventService.closeAgent(contactId, tenantId);
          }
        }
      }
    }
    else {
      // Aktualizacja istniejącej sesji
      boolean outboundAnswered = mappedStatus == CallSession.CallStatus.ACTIVE
          && "OUTBOUND".equals(existing.getDirection())
          && existing.getClientAnsweredAt() == null;
      Instant webhookEndedAt = mappedStatus == CallSession.CallStatus.ENDED && existing.getEndedAt() == null
          ? Instant.now() : null;
      Instant now = Instant.now();
      // compare-and-set on what is stored now: a takeover / agent leg writing meanwhile is not overwritten
      CallSession before = existing;
      CallSession updated = updateSession(before.getCallId(), before, current -> {
        // a session ended meanwhile is not revived by a progress report
        CallSession next = current.getEndedAt() != null && before.getEndedAt() == null
            && mappedStatus != CallSession.CallStatus.ENDED ? current : current.withStatus(mappedStatus);
        if (mappedStatus == CallSession.CallStatus.ACTIVE && next.getAnsweredAt() == null) {
          next = next.withAnsweredAt(now);
        }
        // Dla połączeń OUTBOUND: oznacz moment faktycznego odebrania przez klienta.
        // answeredAt jest ustawiane przez answerCall() (agent kliknął "Odbierz"),
        // ale clientAnsweredAt ustawiamy dopiero gdy Twilio potwierdza in-progress –
        // tylko wtedy rozmowa naprawdę się odbyła i status końcowy powinien być COMPLETED.
        if (outboundAnswered && next.getClientAnsweredAt() == null) {
          next = next.withClientAnsweredAt(now);
        }
        if (webhookEndedAt != null && next.getEndedAt() == null) {
          next = next.withEndedAt(webhookEndedAt);
        }
        return next;
      });
      endedContactId = updated.getContactId();

      if (mappedStatus == CallSession.CallStatus.ENDED && "OUTBOUND".equals(updated.getDirection())
          && updated.getContactId() != null) {
        finishAbortOfEndedCustomerCall(updated);
      }

      // OUTBOUND race condition fix:
      // Gdy klient odbierze telefon, Twilio wysyła StatusCallback z CallStatus=in-progress.
      // Dopiero teraz jest właściwy moment na wejście agenta do konferencji (klient nasłuchuje).
      // agentId musi być w sesji – ustawiony wcześniej przez answerCall().
      if ("OUTBOUND".equals(updated.getDirection())
          && mappedStatus == CallSession.CallStatus.ACTIVE
          && updated.getAgentId() != null
          && updated.getContactId() != null) {
        log.info("[TwilioAdapter] OUTBOUND in-progress: klient odebrał, inicjuję wejście agenta do konferencji: " +
                 "callSid={}, agentId={}, contactId={}",
            callSid, updated.getAgentId(), updated.getContactId());
        // Klient odebrał – anuluj ring timeout aby checkRingTimeouts() nie rozłączył aktywnej rozmowy
        stringRedisTemplate.delete("dialer:timeout:" + callSid);
        // Ustaw flagę "answered" – checkRingTimeouts() rozróżnia wygasły timeout od celowego usunięcia klucza
        stringRedisTemplate.opsForValue().set(
            "dialer:answered:" + callSid, "1", java.time.Duration.ofMinutes(60));
        log.debug("[TwilioAdapter] Połączenie oznaczone jako odebrane przez klienta: callSid={}", callSid);
        // BE-355: the agent's device may have died since answerCall (the address is resolved again, it is never
        // cached). No target = nobody to connect the customer to: end the customer's leg and fail the contact.
        // A resolver failure (database error) must not become a 500 for Twilio and leave the customer in an empty
        // conference: it takes the same abort path (S3).
        if (handledByOutboundAgentLeg(updated)) {
          // BE-360: the agent's phone was rung in parallel with this call - never dial it a second time
          log.debug("[TwilioAdapter] OUTBOUND in-progress: noga agenta mobilnego już istnieje: callSid={}", callSid);
        } else {
          AgentVoiceAddress outboundAddress = null;
          boolean resolverFailed = false;
          try {
            outboundAddress = resolveAgentAddress(updated.getTenantId(), updated.getAgentId()).orElse(null);
          } catch (RuntimeException e) {
            resolverFailed = true;
            log.error("[TwilioAdapter] OUTBOUND in-progress: nie udało się rozstrzygnąć adresu agenta: callId={}, "
                + "agentId={}, error={}", callSid, updated.getAgentId(), TwilioErrors.describe(e), TwilioErrors.scrub(e));
          }
          if (outboundAddress == null) {
            if (!resolverFailed) {
              repairStaleVoiceEndpoint(callSid, updated.getTenantId(), updated.getAgentId());
            }
            abortOutboundWithoutDialTarget(updated);
          } else {
            dialAgentIntoConference(updated, outboundAddress);
          }
        }
      }

      // Backfill sip_call_id dla połączeń wychodzących.
      // persistOutboundContact() tworzy rekord contact PRZED wywołaniem Twilio API,
      // więc channel_metadata.sip_call_id jest null (callSid jeszcze nieznany).
      // Przy pierwszym StatusCallback (initiated/ringing) uzupełniamy sip_call_id,
      // aby findContactIdByCallSid, updateConferenceSidInMetadata i inne metody
      // mogły znaleźć rekord kontaktu po callSid.
      if (updated.getContactId() != null && tenantId != null) {
        try {
          contactService.backfillCallSidInMetadata(updated.getContactId(), callSid, tenantId);
        } catch (Exception backfillEx) {
          log.warn("[TwilioAdapter] Nie udało się backfillować sip_call_id: " +
                   "contactId={}, callSid={}, error={}",
              updated.getContactId(), callSid, TwilioErrors.describe(backfillEx));
        }
      }

      // Jeśli persistOutboundContact() zwróciła null (błąd DB) i contactId nie ma w sesji,
      // spróbuj odtworzyć contactId z DB po właśnie wgryziony callSid.
      // Dzięki temu answerCall() będzie mógł wywołać dialAgentIntoConference().
      if (updated.getContactId() == null && tenantId != null) {
        try {
          UUID recoveredContactId = contactService.findContactIdByCallSid(callSid, tenantId)
              .orElse(null);
          if (recoveredContactId != null) {
            updated = updateSession(updated.getCallId(), updated,
                current -> current.withContactId(recoveredContactId));
            endedContactId = recoveredContactId;
            log.info("[TwilioAdapter] Odtworzono contactId z DB dla outbound: callSid={}, contactId={}",
                callSid, recoveredContactId);
          }
        } catch (Exception recoverEx) {
          log.warn("[TwilioAdapter] Nie udało się odtworzyć contactId z DB: callSid={}, error={}",
              callSid, TwilioErrors.describe(recoverEx));
        }
      }

      if (webhookEndedAt != null && updated.getContactId() != null
              && !"CONSULTATION".equals(updated.getDirection())) {
        // Jeśli klient rozłączył się zanim agent odebrał (answeredAt == null),
        // status kontaktu to ABANDONED (inbound) lub NOT_REACHED (outbound), a nie COMPLETED.
        // BE-360: after a failed agent leg the outcome is ERROR, whatever the customer leg reports later
        // BE-433: a dialer / callback customer who gave up while phones were ringing has abandoned the call
        String contactDbStatus = agentFailureReported(updated.getTenantId(), updated.getContactId()) ? "ERROR"
            : releaseIfNoAgentTookDialerCall(updated) ? "ABANDONED" : resolveContactEndStatus(updated);
        // BE-341: a caller who hangs up in the IVR after the bot finished their matter has not abandoned anything
        boolean handledByBot = "ABANDONED".equals(contactDbStatus) && contactService.completeIfHandledByBot(
            updated.getContactId(), updated.getTenantId(), webhookEndedAt);
        if (handledByBot) {
          contactDbStatus = "COMPLETED";
        }
        boolean updated2 = handledByBot || contactService.updateContactStatusIfNotTerminal(
            updated.getContactId(), updated.getTenantId(), contactDbStatus, webhookEndedAt);
        if (updated2) {
          log.info("[TwilioAdapter] Aktualizacja statusu kontaktu na {}: contactId={}, answeredAt={}",
              contactDbStatus, updated.getContactId(), updated.getAnsweredAt());
        } else {
          log.debug("[TwilioAdapter] Status kontaktu {} pominięty (już terminalny): contactId={}",
              contactDbStatus, updated.getContactId());
        }
        contactEventService.closeAgent(updated.getContactId(), updated.getTenantId());
        contactEventService.closeHold(updated.getContactId(), updated.getTenantId());
        if ("ABANDONED".equals(contactDbStatus)) {
          contactEventService.closeQueue(updated.getContactId(), updated.getTenantId());
        }
      }
    }

    if (endedContactId == null) {
      endedContactId = existing.getContactId();
    }

    if (mappedStatus == CallSession.CallStatus.ENDED) {
      // Klient mógł rozłączyć się będąc jeszcze w IVR (przed HANGUP/QUEUE_TRANSFER) –
      // usuń osieroconą sesję IVR, jeśli istnieje.
      stringRedisTemplate.delete(IVR_SESSION_KEY_PREFIX + callSid);

      // BE-312: nothing else closes the IVR / VOICEBOT stages of a caller who hangs up there. Only open stages
      // are touched, so an outcome written earlier (escalation, fallback, bot) stays.
      if (endedContactId != null && existing.getTenantId() != null
          && !"CONSULTATION".equals(existing.getDirection())) {
        contactEventService.closeVoicebotIfOpen(endedContactId, existing.getTenantId());
        contactEventService.closeIvrIfOpen(endedContactId, existing.getTenantId());
      }
    }

    if (eventType != null) {
      UUID effectiveTenantId = (tenantId != null) ? tenantId : existing.getTenantId();
      if (effectiveTenantId == null) {
        log.warn("[TwilioAdapter] Brak tenantId dla callSid={} – event {} nie zostanie wysłany do WebSocket",
            callSid, eventType);
      }

      // Bug 1a: Gdy klient rozłączył się przed odebraniem przez agenta, sesja Redis nie ma agentId
      // (routing ustawia agentId tylko w Contact DB, nie w CallSession).
      // Pobieramy agentId z DB aby CALL_HANGUP dotarł do właściwego agenta i jego softfon przestał dzwonić.
      UUID effectiveAgentId = existing.getAgentId();
      if (eventType == CallEvent.EventType.CALL_HANGUP
          && effectiveAgentId == null
          && existing.getContactId() != null
          && effectiveTenantId != null) {
        try {
          Optional<Contact> contactOpt = contactService.findContactEntity(existing.getContactId(), effectiveTenantId);
          if (contactOpt.isPresent() && contactOpt.get().getAgentId() != null) {
            effectiveAgentId = contactOpt.get().getAgentId();
            log.debug("[TwilioAdapter] Uzupełniono agentId z Contact DB dla CALL_HANGUP: " +
                      "callSid={}, contactId={}, agentId={}",
                callSid, existing.getContactId(), effectiveAgentId);
          }
        } catch (Exception e) {
          log.warn("[TwilioAdapter] Nie udało się pobrać agentId z Contact DB dla CALL_HANGUP: " +
                   "callSid={}, contactId={}, error={}",
              callSid, existing.getContactId(), TwilioErrors.describe(e));
        }
      }

      // Bug 1b: Gdy klient rozłącza się zanim agent odebrał (softfon dzwoni), noga agenta
      // (agentCallSid) musi być aktywnie rozłączona przez Twilio REST API.
      // Bez tego softfon agenta pozostaje w stanie RINGING w nieskończoność.
      // BE-356: the agent leg of a MOBILE agent (ring-first) is ended by the coordinator with the right status
      // (canceled while ringing, completed once answered); the legacy "completed" below is for the browser path.
      boolean ringFirstLeg = false;
      if (eventType == CallEvent.EventType.CALL_HANGUP && existing.getContactId() != null
          && effectiveTenantId != null && !"CONSULTATION".equals(existing.getDirection())) {
        try {
          ringFirstLeg = requireRingFirst().onCustomerHangup(effectiveTenantId, existing.getContactId());
        } catch (RuntimeException e) {
          log.error("[TwilioAdapter] Ring-first: błąd kończenia nogi po rozłączeniu klienta: callSid={}, error={}",
              callSid, TwilioErrors.describe(e), TwilioErrors.scrub(e));
          // falls back to the legacy end: a leg that keeps ringing on a phone is worse than a doubled end request
        }
      }
      if (eventType == CallEvent.EventType.CALL_HANGUP && existing.getAgentCallSid() != null && !ringFirstLeg) {
        try {
          Call.updater(existing.getAgentCallSid())
              .setStatus(Call.UpdateStatus.COMPLETED)
              .update(resolveRestClient(effectiveTenantId));
          log.info("[TwilioAdapter] Noga agenta anulowana po rozłączeniu klienta: " +
                   "agentCallSid={}, callSid={}", existing.getAgentCallSid(), callSid);
        } catch (ApiException e) {
          if (TwilioErrors.isNotFound(e)) {
            log.debug("[TwilioAdapter] Noga agenta już zakończona (idempotentne): " +
                      "agentCallSid={}, code={}", existing.getAgentCallSid(), e.getCode());
          } else {
            log.warn("[TwilioAdapter] Błąd przy anulowaniu nogi agenta: " +
                     "agentCallSid={}, code={}, msg={}",
                existing.getAgentCallSid(), e.getCode(), TwilioErrors.describe(e));
          }
        } catch (Exception e) {
          log.warn("[TwilioAdapter] Nieoczekiwany błąd przy anulowaniu nogi agenta: " +
                   "agentCallSid={}, error={}", existing.getAgentCallSid(), TwilioErrors.describe(e));
        }
      }

      // Noga konsultacyjna odebrana przez cel – powiadom Agent1 aby aktywował przycisk "Przekaż".
      // Warunek: noga CONSULTATION, status wchodzi w ACTIVE, answeredAt jeszcze nie ustawione
      // (żeby nie wysyłać duplikatu przy kolejnych callbackach) i kontakt powiązany.
      if ("CONSULTATION".equals(existing.getDirection())
              && mappedStatus == CallSession.CallStatus.ACTIVE
              && existing.getAnsweredAt() == null
              && existing.getContactId() != null) {
        final UUID cTenantId  = existing.getTenantId();
        final UUID cContactId = existing.getContactId();
        final String cCallSid = callSid;
        final String cFrom    = existing.getFrom();
        final String cTo      = existing.getTo();
        try {
          contactService.findContactEntity(cContactId, cTenantId)
              .map(Contact::getAgentId)
              .ifPresent(originatingAgentId -> {
                log.info("[TwilioAdapter] Konsultacja odebrana – CALL_CONSULT_ANSWERED do inicjatora: agentId={}, callSid={}",
                         originatingAgentId, cCallSid);
                eventPublisher.publishConsultAnswered(
                    cCallSid, cTenantId, originatingAgentId, cContactId, cFrom, cTo);
              });
        } catch (Exception e) {
          log.warn("[TwilioAdapter] Błąd wysyłania CALL_CONSULT_ANSWERED: callSid={}, error={}", callSid, TwilioErrors.describe(e));
        }
        // Nie przerywamy – normalny przepływ eventów kontynuuje (aktualizacja sesji itp.)
      }

      // Guard: dla nogi CONSULTATION zakończonej przez hangupCall() – pomijamy CALL_HANGUP.
      // hangupCall() ustawia endedAt i publikuje CALL_CONSULT_CANCELLED (lub CALL_HANGUP gdy brak agentId).
      // Twilio wyśle późniejszy status callback "completed" – bez tego guardu wysłalibyśmy
      // CALL_HANGUP do Agent2 i otworzyli ekran ACW mimo że konsultacja była już obsłużona.
      if ("CONSULTATION".equals(existing.getDirection())
              && eventType == CallEvent.EventType.CALL_HANGUP
              && existing.getEndedAt() != null) {
        log.debug("[TwilioAdapter] Skip CALL_HANGUP dla już obsłużonej nogi CONSULTATION: callSid={}", callSid);
        return;
      }

      // Gdy noga konsultacyjna kończy się przez webhook (no-answer, busy, failed) –
      // tzn. NIE przez jawne hangupCall() agenta – Agent2 (inicjujący konsultację)
      // musi dostać CALL_CONSULT_CANCELLED żeby zamknął panel attended transfer.
      // agentId w sesji to Agent1 (cel konsultacji); Agent2 to aktualny właściciel kontaktu.
      if ("CONSULTATION".equals(existing.getDirection())
              && eventType == CallEvent.EventType.CALL_HANGUP
              && existing.getEndedAt() == null  // nie obsłużone przez hangupCall()
              && existing.getContactId() != null) {
        final UUID consultTenantId  = existing.getTenantId();
        final UUID consultContactId = existing.getContactId();
        final String consultCallSid = callSid;
        final String consultStatus  = callStatus;
        final String consultFrom    = existing.getFrom();
        final String consultTo      = existing.getTo();
        try {
          contactService.findContactEntity(consultContactId, consultTenantId)
              .map(Contact::getAgentId)
              .ifPresent(originatingAgentId -> {
                log.info("[TwilioAdapter] Konsultacja zakończona przez Twilio ({}) – " +
                         "wysyłam CALL_CONSULT_CANCELLED do inicjatora: agentId={}, callSid={}",
                         consultStatus, originatingAgentId, consultCallSid);
                eventPublisher.publishConsultCancelled(
                    consultCallSid, consultTenantId, originatingAgentId,
                    consultContactId, consultFrom, consultTo);
              });
        } catch (Exception e) {
          log.warn("[TwilioAdapter] Błąd wysyłania CALL_CONSULT_CANCELLED po nieudanej konsultacji: " +
                   "callSid={}, error={}", callSid, TwilioErrors.describe(e));
        }
        // Nie wysyłamy CALL_HANGUP — CONSULT_CANCELLED wystarczy.
        // CALL_HANGUP z contactId nowego kontaktu byłby interpretowany przez frontend Agent2
        // jako zakończenie aktywnej rozmowy z klientem i wywołałby disconnectAll().
        return;
      }

      if (eventType == CallEvent.EventType.CALL_HANGUP
          && agentFailureReported(effectiveTenantId, existing.getContactId())) {
        log.debug("[TwilioAdapter] CALL_HANGUP pominięty - zgłoszono już nieudaną nogę agenta: callSid={}", callSid);
        return;
      }

      publishWebhookEvent(eventType, callSid, effectiveTenantId,
          effectiveAgentId, from, to, existing.getContactId(), callStatus);
    }
  }

  /**
   * Zwraca liczbę aktywnych sesji (dla testów i monitoringu).
   *
   * <p>Po migracji na Redis skanowanie wszystkich kluczy {@code call-session:*} byłoby
   * kosztowną operacją O(N) na całym keyspace. Metoda zwraca -1 jako sygnał że
   * metryka nie jest dostępna po stronie aplikacji – monitoring powinien używać
   * dedykowanego endpointu lub Redis SCAN na potrzeby testów.
   */
  public int getActiveSessionCount() {
    return -1;
  }

  /**
   * Rejestruje połączenie przychodzące w lokalnym cache sesji.
   *
   * <p>Idempotentne – jeśli sesja dla danego callSid już istnieje, nie nadpisuje jej.
   * Wywoływane przez {@code TwilioWebhookController.handleVoiceWebhook()} bezpośrednio
   * po utworzeniu rekordu contact w DB, zanim StatusCallback od Twilio dotrze do serwera.
   *
   * @param callSid   Twilio Call SID (np. CAxxxxxxxx)
   * @param from      numer dzwoniącego w formacie E.164
   * @param to        numer docelowy (Twilio phone number)
   * @param tenantId  UUID tenanta powiązanego z połączeniem
   * @param contactId UUID rekordu contact utworzonego w DB
   */
  public void registerIncomingCall(String callSid, String from, String to,
                                    UUID tenantId, UUID contactId) {
    // Idempotentne – nie nadpisujemy istniejącej sesji (computeIfAbsent semantics przez Redis)
    if (loadSessionFromRedis(callSid) == null) {
      CallSession session = CallSession.builder()
          .callId(callSid)
          .tenantId(tenantId)
          .from(from)
          .to(to)
          .status(CallSession.CallStatus.RINGING)
          .startedAt(Instant.now())
          .contactId(contactId)
          .customerCallSid(callSid)  // callSid klienta = SID przychodzącego połączenia
          .build();
      saveSession(session);
      log.info("[TwilioAdapter] Zarejestrowano połączenie przychodzące: callSid={}, " +
               "contactId={}, tenant={}", callSid, contactId, tenantId);
    }
  }

  // =========================================================================
  // Prywatne metody pomocnicze
  // =========================================================================

  // =========================================================================
  // Fallback nagrania (Naprawa 3)
  // =========================================================================

  /**
   * Wyznacza końcowy status rekordu contact na podstawie stanu sesji.
   *
   * <ul>
   *   <li>Połączenie OUTBOUND, klient odebrał ({@code clientAnsweredAt != null}) → {@code COMPLETED}</li>
   *   <li>Połączenie OUTBOUND, klient nie odebrał ({@code clientAnsweredAt == null}) → {@code NOT_REACHED}</li>
   *   <li>Połączenie INBOUND, agent odebrał ({@code answeredAt != null}) → {@code COMPLETED}</li>
   *   <li>Połączenie INBOUND, nikt nie odebrał → {@code ABANDONED}</li>
   * </ul>
   *
   * <p>Dla OUTBOUND używamy {@link CallSession#getClientAnsweredAt()} zamiast {@link CallSession#getAnsweredAt()},
   * ponieważ {@code answeredAt} jest ustawiane gdy agent kliknie "Odbierz" (nawet zanim klient podniesie
   * słuchawkę), a {@code clientAnsweredAt} dopiero gdy Twilio wyśle {@code StatusCallback in-progress}
   * — czyli gdy rozmowa naprawdę się nawiązała.
   */
  private String resolveContactEndStatus(CallSession session) {
    if ("OUTBOUND".equals(session.getDirection())) {
      // Dla OUTBOUND: COMPLETED tylko gdy klient faktycznie odebrał (Twilio in-progress webhook)
      return session.getClientAnsweredAt() != null ? "COMPLETED" : "NOT_REACHED";
    }
    // Dla INBOUND: COMPLETED gdy agent odebrał, ABANDONED gdy nie
    return session.getAnsweredAt() != null ? "COMPLETED" : "ABANDONED";
  }

  /**
   * Planuje asynchroniczne sprawdzenie nagrania przez Twilio REST API po 90 sekundach.
   *
   * <p>Twilio wysyła {@code recordingStatusCallback} asynchronicznie (~2 min po zakończeniu).
   * Jeśli callback nie dotrze (restart aplikacji, 502, timeout sieci), nagranie nigdy
   * nie trafi do DB. Ta metoda stanowi zabezpieczenie fallback: po 90s odpytuje
   * Twilio Recording API i jeśli znajdzie nagranie a {@code recording_url} w DB jest null,
   * pobiera je i zapisuje.
   *
   * <p>TenantContext jest przechwytywany przed fork wątku (snapshot), a odtwarzany
   * w wątku roboczym ({@code restore}) z obowiązkowym {@code clear()} w {@code finally}.
   *
   * @param callSid   Twilio Call SID
   * @param contactId UUID kontaktu powiązanego z połączeniem
   * @param tenantId  UUID tenanta
   */
  private void scheduleRecordingFallback(String callSid, UUID contactId, UUID tenantId) {
    TenantContext.Snapshot snapshot = TenantContext.snapshot();

    CompletableFuture.delayedExecutor(90, TimeUnit.SECONDS).execute(() -> {
      TenantContext.restore(snapshot);
      try {
        log.debug("[TwilioAdapter] Fallback nagrania: sprawdzam Twilio Recording API dla callSid={}, " +
                 "contactId={}, tenantId={}", callSid, contactId, tenantId);

        // Sprawdź czy nagranie nie zostało już zapisane przez normalny webhook
        boolean alreadySaved = contactService.findRecordingUrl(contactId, tenantId)
            .filter(url -> url != null && !url.isBlank())
            .isPresent();
        if (alreadySaved) {
          log.debug("[TwilioAdapter] Fallback nagrania: recording_url już istnieje, pomijam. " +
                   "callSid={}, contactId={}", callSid, contactId);
          return;
        }

        // Pobierz nagrania przez Twilio call.Recording REST API
        Iterable<Recording> recordings;
        try {
          recordings = Recording.reader(callSid).read(resolveRestClient(tenantId));
        } catch (ApiException e) {
          // Nagranie może nie istnieć gdy rozmowa trwała <1s lub nagrywanie było wyłączone
          log.info("[TwilioAdapter] Fallback nagrania: brak nagrań w Twilio API dla callSid={} " +
                   "(code={}, message={})", callSid, e.getCode(), TwilioErrors.describe(e));
          return;
        }

        if (recordings == null || !recordings.iterator().hasNext()) {
          log.info("[TwilioAdapter] Fallback nagrania: Twilio nie zwrócił nagrań dla callSid={}. " +
                   "Rozmowa była zbyt krótka lub nagrywanie wyłączone.", callSid);
          return;
        }

        Recording recording = recordings.iterator().next();
        String recordingSid = recording.getSid();
        // Twilio Recording URL – dopisanie .mp3 daje bezpośredni link do pliku audio
        String recordingUrl = "https://api.twilio.com/2010-04-01/Accounts/"
            + resolveAccountSid(tenantId)
            + "/Recordings/" + recordingSid + ".mp3";

        log.info("[TwilioAdapter] Fallback nagrania: znaleziono nagranie – pobieranie. " +
                 "callSid={}, recordingSid={}, contactId={}", callSid, recordingSid, contactId);

        // Deleguj pobranie i upload do istniejącego serwisu (ten sam flow co normalny webhook)
        recordingDownloadService.downloadAndStore(
            recordingUrl, recordingSid, callSid, null, contactId, tenantId);

      } catch (Exception e) {
        log.error("[TwilioAdapter] Fallback nagrania: nieoczekiwany błąd dla callSid={}, " +
                  "contactId={}: {}", callSid, contactId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      } finally {
        TenantContext.clear();
      }
    });
  }

  // =========================================================================
  // Metody zarządzania sesjami w Redis
  // =========================================================================

  /**
   * Zapisuje sesję połączenia w Redis z TTL 24h.
   *
   * <p>TTL 24h pokrywa najdłuższe możliwe połączenie (Twilio max ~4h) plus bufor
   * na callbacki docierające do ~2 min po zakończeniu rozmowy.
   *
   * <p>Gdy sesja zawiera {@code contactId}, atomowo tworzy też indeks odwrotny
   * {@code contact-session-index:{contactId}} → {@code callSid}. Indeks umożliwia
   * {@link #requireSession} znalezienie sesji gdy frontend przekazuje UUID kontaktu
   * zamiast Twilio CallSid, nawet gdy {@code channel_metadata->>'sip_call_id'} jest
   * tymczasowo null w bazie danych.
   *
   * @param session sesja do zapisania
   */
  private void saveSession(CallSession session) {
    String key = SESSION_KEY_PREFIX + session.getCallId();
    redisTemplate.opsForValue().set(key, session, RedisConfig.TTL_CALL_SESSION);

    indexByContact(session);
  }

  private void indexByContact(CallSession session) {
    // Indeks odwrotny contactId → callSid: pozwala requireSession() znaleźć sesję
    // gdy AgentCallController przekazuje UUID kontaktu zamiast CA-SID.
    // StringRedisTemplate (nie GenericJacksonJsonRedisSerializer) – wartość przechowywana
    // jako czysty String bez cudzysłowów JSON. Nie nadpisujemy istniejącego wpisu –
    // pierwszy callSid wygrywa (idempotentne).
    if (session.getContactId() != null) {
      String indexKey = CONTACT_SESSION_INDEX_PREFIX + session.getContactId().toString();
      stringRedisTemplate.opsForValue().setIfAbsent(indexKey, session.getCallId(), RedisConfig.TTL_CALL_SESSION);
    }
  }

  /**
   * Odczytuje sesję połączenia z Redis.
   *
   * @param callId Twilio Call SID
   * @return sesja lub {@code null} gdy nie istnieje
   */
  private CallSession loadSessionFromRedis(String callId) {
    Object raw = redisTemplate.opsForValue().get(SESSION_KEY_PREFIX + callId);
    if (raw instanceof CallSession session) {
      return session;
    }
    return null;
  }

  /**
   * Implementacja interfejsowej metody {@link TelephonyAdapter#getSession(String)}.
   *
   * <p>Zwraca Optional zamiast rzucania wyjątku – używane do weryfikacji cross-tenant
   * przy bridge/transfer bez konieczności łapania TelephonyException w warstwie domenowej.
   *
   * @param callId Twilio Call SID
   * @return Optional z sesją lub empty gdy sesja nie istnieje w Redis
   */
  @Override
  public java.util.Optional<CallSession> getSession(String callId) {
    return java.util.Optional.ofNullable(loadSessionFromRedis(callId));
  }

  /**
   * Tenant, do którego należy sesja połączenia – do sprawdzania własności w webhookach.
   * W odróżnieniu od {@link #getSession} nie traktuje nieczytelnej sesji jak braku sesji.
   *
   * @param callId Twilio Call SID
   * @return tenant sesji lub empty gdy sesja nie istnieje
   * @throws RuntimeException gdy właściciela nie da się ustalić (błąd Redis, nieoczekiwany typ,
   *                          sesja bez tenanta)
   */
  public java.util.Optional<UUID> findSessionTenantId(String callId) {
    Object raw = redisTemplate.opsForValue().get(SESSION_KEY_PREFIX + callId);
    if (raw == null) {
      return java.util.Optional.empty();
    }
    if (raw instanceof CallSession session && session.getTenantId() != null) {
      return java.util.Optional.of(session.getTenantId());
    }
    throw new IllegalStateException("Call session without a readable owner: callId=" + callId);
  }

  /**
   * Usuwa sesję z Redis. Gdy sesja zawiera {@code contactId}, usuwa też indeks odwrotny.
   *
   * @param callId Twilio Call SID
   */
  private void deleteSession(String callId) {
    CallSession session = loadSessionFromRedis(callId);
    redisTemplate.delete(SESSION_KEY_PREFIX + callId);
    if (session != null && session.getContactId() != null) {
      stringRedisTemplate.delete(CONTACT_SESSION_INDEX_PREFIX + session.getContactId().toString());
    }
  }

  private CallSession executeBlindTransfer(String callId, String target, CallSession session) {
    String twilioCallSid = session.getCallId();
    try {
      // Twilio Client wymaga <Client>identity</Client>, a nie <Number> z prefiksem klienta
      String dialNoun = AgentVoiceAddressResolver.isClientTarget(target)
          ? "<Client>" + AgentVoiceAddressResolver.clientIdentityOf(target) + "</Client>"
          : "<Number>" + target + "</Number>";
      String twiml = "<Response><Dial>" + dialNoun + "</Dial></Response>";

      Call.updater(twilioCallSid)
          .setTwiml(new Twiml(twiml))
          .update(resolveRestClient(session.getTenantId()));

    }
    catch (ApiException e) {
      log.error("[TwilioAdapter] Błąd Twilio API przy blind transfer callId={}, twilioCallSid={}: {}",
          callId, twilioCallSid, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wykonać blind transfer: " + TwilioErrors.describe(e), e);
    }

    Instant now = Instant.now();

    UUID originalContactId = session.getContactId();
    if (originalContactId != null) {
      try {
        contactService.updateContactStatusOnTelephonyEvent(
            originalContactId, session.getTenantId(), "TRANSFERRED", now);
        log.info("[TwilioAdapter] Kontakt oznaczony jako TRANSFERRED (blind agent): contactId={}", originalContactId);
      } catch (Exception e) {
        log.error("[TwilioAdapter] Błąd aktualizacji statusu na TRANSFERRED: contactId={}, error={}",
            originalContactId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      }
    }

    CallSession transferred = session
        .withStatus(CallSession.CallStatus.TRANSFERRED)
        .withEndedAt(now);
    saveSession(transferred);

    log.info("[TwilioAdapter] Blind transfer wykonany: callId={}, target={}", callId, target);

    eventPublisher.publishTransferred(
        callId, session.getTenantId(), session.getAgentId(),
        session.getFrom(), session.getTo(), target, TransferType.BLIND.name()
    );

    return transferred;
  }

  private CallSession executeAttendedTransfer(String callId, String target, CallSession session) {
    // Wstrzymaj oryginalne połączenie
    saveSession(session.withStatus(CallSession.CallStatus.ON_HOLD));

    try {
      // TwiML drugiej nogi: agent2 dołącza do konferencji klienta w trybie oczekiwania
      // (startConferenceOnEnter="false") — konferencja nie startuje dopóki nie zostanie
      // wywołany bridgeCalls(), który zakończy nogę agenta1 i pozwoli klientowi usłyszeć
      // agent2. Nazwa konferencji jest taka sama jak konferencja klienta, więc po bridge
      // obaj będą w jednym pokoju audio.
      // Używamy conferenceName z sesji (ustalonego w dialAgentIntoConference), żeby nie zgubić
      // właściwej konferencji po updateSessionContact(), która zmienia session.getContactId().
      String conferenceName = session.getConferenceName() != null
          ? session.getConferenceName()
          : "contact-" + session.getContactId().toString();
      String consultTwiml = consultationTwiml(conferenceName);

      // Inicjuj nowe połączenie do target (druga noga)
      var secondLegCreator = Call.creator(
          new PhoneNumber(target),
          new PhoneNumber(resolvePhoneNumber(session.getTenantId())),
          new Twiml(consultTwiml)
      );
      String rawBase = buildRawWebhookBaseUrl(session.getTenantId());
      if (rawBase != null) {
        secondLegCreator.setStatusCallback(URI.create(rawBase + "?tenantId=" + session.getTenantId()));
        secondLegCreator.setStatusCallbackMethod(com.twilio.http.HttpMethod.POST);
        secondLegCreator.setStatusCallbackEvent(java.util.List.of("answered", "completed", "canceled"));
      }
      Call secondLegCall = secondLegCreator.create(resolveRestClient(session.getTenantId()));

      String secondLegSid = secondLegCall.getSid();
      Instant now = Instant.now();

      // Wyciągnij targetAgentId gdy cel to Twilio Client (obie identity: web i mobilna) - parsowanie w resolverze
      UUID targetAgentId = null;
      if (AgentVoiceAddressResolver.isClientTarget(target)) {
        targetAgentId = AgentVoiceAddressResolver.parseUserId(target).orElse(null);
        if (targetAgentId == null) {
          log.warn("[TwilioAdapter] Nie można sparsować targetAgentId z target={}", target);
        }
      }

      // Druga noga (consultation leg): contactId powiązany z oryginalnym kontaktem – potrzebny
      // do wyszukania konferencji po nazwie ("contact-{contactId}") w bridgeCalls() i pomijania
      // dialAgentIntoConference dla tej nogi. direction="CONSULTATION" zapobiega nadpisywaniu
      // statusu kontaktu w hangupCall() i handleWebhookStatusUpdate().
      // customerCallSid kopiowany z sesji Agent1 – bridgeCalls() użyje go do redirect klienta.
      // (targetAgentId null dla transferu na numer zewnętrzny – relay użyje broadcastu do tenanta)
      CallSession secondLeg = CallSession.builder()
          .callId(secondLegSid)
          .tenantId(session.getTenantId())
          .agentId(targetAgentId)
          .contactId(session.getContactId())          // needed for conference lookup in bridgeCalls
          .from(session.getFrom())                    // preserve customer's number through transfer chain
          .to(target)
          .status(mapTwilioStatus(secondLegCall.getStatus()))
          .startedAt(now)
          .direction("CONSULTATION")                  // prevents contact status overwrite for this leg
          .conferenceName(conferenceName)             // preserve actual conference for bridge chain
          .customerCallSid(session.getCustomerCallSid()) // propagate for bridgeCalls() redirect
          .build();

      saveSession(secondLeg);

      log.info("[TwilioAdapter] Attended transfer – 2nd leg: callId={}, secondLegSid={}, target={}, " +
               "originalContactId={}, targetAgentId={}",
          callId, secondLegSid, target, session.getContactId(), targetAgentId);

      // Resolve the customer's actual phone number from the Contact record.
      // session.getFrom() is unreliable for outbound/transferred calls — it holds the
      // company's outbound Twilio number (+48732096332) instead of the customer's number.
      // Contact.remoteAddress is always set to the remote party (customer) at contact creation.
      String customerPhone = session.getFrom(); // fallback
      UUID sessionContactId = session.getContactId();
      if (sessionContactId != null) {
          try {
              customerPhone = contactService
                  .findContactEntity(sessionContactId, session.getTenantId())
                  .map(Contact::getRemoteAddress)
                  .filter(addr -> addr != null && !addr.isBlank())
                  .orElse(customerPhone);
          } catch (Exception e) {
              log.warn("[TwilioAdapter] Nie udało się odczytać remoteAddress kontaktu {}: {}",
                  sessionContactId, TwilioErrors.describe(e));
          }
      }
      CustomerCliResult customerInfo = cliLookupService
          .lookupCustomer(customerPhone, session.getTenantId())
          .orElse(null);

      // Publikuj CALL_TRANSFER_CONSULT (nie CALL_INCOMING) – IvrCallListener jest zbindowany
      // tylko do call.incoming, więc IVR nie zostanie uruchomiony dla tej nogi.
      // RabbitToWebSocketRelay przekaże event do docelowego agenta z kontekstem konsultacji.
      eventPublisher.publishTransferConsult(
          secondLegSid,
          session.getTenantId(),
          targetAgentId,
          session.getAgentId(),      // agent inicjujący konsultację
          session.getContactId(),    // oryginalny kontakt (klient)
          customerPhone,             // customer's phone number (original call's from)
          target,
          customerInfo);             // CLI lookup result – nazwa klienta dla Agent2

      return secondLeg;

    }
    catch (ApiException e) {
      // Przywróć oryginalne połączenie do ACTIVE gdy inicjacja 2nd leg się nie udała
      saveSession(session.withStatus(CallSession.CallStatus.ACTIVE));
      log.error("[TwilioAdapter] Błąd Twilio API przy attended transfer callId={}: {}",
          callId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      throw new TelephonyException(callId,
          "Nie można wykonać attended transfer: " + TwilioErrors.describe(e), e);
    }
  }

  private CallSession requireSession(String callId) {
    CallSession session = loadSessionFromRedis(callId);
    if (session == null) {
      // Fallback 1: callId may be a contactId (UUID from DB) sent by the frontend.
      // First try the Redis reverse index (contact-session-index:{contactId} → callSid).
      // This is faster and more reliable than a DB lookup because it is written atomically
      // in saveSession() whenever a session with contactId is persisted. The DB lookup
      // (channel_metadata->>'sip_call_id') can return null when:
      //   a) an OUTBOUND contact was created before Twilio returned a callSid (backfill pending)
      //   b) the DB write failed while the Redis session was already registered
      try {
        UUID contactId = UUID.fromString(callId);

        // Fallback 1a: Redis reverse index (no DB roundtrip)
        // Używamy StringRedisTemplate – wartość to czysty String CA... bez cudzysłowów JSON.
        String indexKey = CONTACT_SESSION_INDEX_PREFIX + contactId.toString();
        String resolvedCallSid = stringRedisTemplate.opsForValue().get(indexKey);
        if (resolvedCallSid != null) {
          session = loadSessionFromRedis(resolvedCallSid);
          if (session != null) {
            log.debug("[TwilioAdapter] Sesja znaleziona przez indeks Redis: contactId={}, callSid={}",
                contactId, resolvedCallSid);
          }
        }

        // Fallback 1b: DB lookup (sip_call_id in channel_metadata)
        if (session == null) {
          UUID tenantId = TenantContext.getTenantId();
          if (tenantId != null) {
            session = contactService.findCallSidByContactId(contactId, tenantId)
                .map(this::loadSessionFromRedis)
                .orElse(null);
            if (session != null) {
              log.debug("[TwilioAdapter] Sesja znaleziona przez DB lookup sip_call_id: contactId={}", contactId);
            }
          }
        }
      } catch (IllegalArgumentException ignored) {
        // callId is not a valid UUID — not a contactId, skip fallback
      } catch (Exception e) {
        log.debug("[TwilioAdapter] Błąd lookup callSid po contactId: callId={}, error={}",
            callId, TwilioErrors.describe(e));
      }
    }
    // Fallback 2: sesja może nie istnieć w Redis gdy StatusCallback nie dotarł jeszcze.
    // Próbujemy odtworzyć sesję na podstawie callSid z DB (tabela contact, pole channelMetadata).
    if (session == null && callId.startsWith("CA")) {
      session = tryRestoreSessionFromDb(callId);
    }
    if (session == null) {
      throw new TelephonyException(callId, "Sesja połączenia nie istnieje: " + callId);
    }
    return session;
  }

  /**
   * Próbuje odtworzyć sesję połączenia z bazy danych gdy nie ma jej w Redis.
   *
   * <p>Sytuacja może wystąpić gdy:
   * <ul>
   *   <li>StatusCallback od Twilio nie dotarł jeszcze przed akcją agenta</li>
   *   <li>Redis był niedostępny przez krótki czas i sesja wygasła (TTL 24h)</li>
   * </ul>
   *
   * @param callSid Twilio Call SID (CA...)
   * @return odtworzona {@link CallSession} lub {@code null} gdy nie znaleziono w DB
   */
  private CallSession tryRestoreSessionFromDb(String callSid) {
    try {
      UUID tenantId = TenantContext.getTenantId();
      if (tenantId == null) return null;
      return contactService.findContactIdByCallSid(callSid, tenantId)
          .map(contactId -> {
            CallSession restored = CallSession.builder()
                .callId(callSid)
                .tenantId(tenantId)
                .status(CallSession.CallStatus.RINGING)
                .startedAt(Instant.now())
                .contactId(contactId)
                .build();
            saveSession(restored);
            log.warn("[TwilioAdapter] Sesja odtworzona z DB (brak w Redis): callSid={}, " +
                     "contactId={}, tenant={}", callSid, contactId, tenantId);
            return restored;
          })
          .orElse(null);
    } catch (Exception e) {
      log.debug("[TwilioAdapter] Nie udało się odtworzyć sesji z DB: callSid={}, error={}",
                callSid, TwilioErrors.describe(e));
      return null;
    }
  }

  private void validateBridgeable(CallSession session) {
    if (session.getStatus() != CallSession.CallStatus.ACTIVE
        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
      throw new TelephonyException(session.getCallId(),
          "Sesja nie może być bridgowana w stanie: " + session.getStatus());
    }
  }

  /**
   * Zwraca numer telefonu Twilio dla danego tenanta.
   *
   * <p>Priorytet: per-tenant (config JSONB {@code twilio_phone_number})
   * → globalny fallback ({@code twilio.phone-number}).
   *
   * @param tenantId UUID tenanta
   * @return numer telefonu w formacie E.164
   * @throws TelephonyException gdy ani per-tenant, ani globalny numer nie jest skonfigurowany
   */
  public String resolvePhoneNumber(UUID tenantId) {
    if (tenantId != null) {
      try {
        String perTenantNumber = tenantService.findTenantEntity(tenantId)
            .map(Tenant::getTwilioPhoneNumber)
            .orElse(null);
        if (StringUtils.hasText(perTenantNumber)) {
          log.debug("[TwilioAdapter] Używam per-tenant numeru Twilio: tenantId={}", tenantId);
          return perTenantNumber;
        }
      } catch (Exception e) {
        log.warn("[TwilioAdapter] Błąd odczytu per-tenant numeru Twilio dla tenantId={}: {} – " +
                 "fallback do konfiguracji globalnej", tenantId, TwilioErrors.describe(e));
      }
    }

    String globalNumber = twilioProperties.getPhoneNumber();
    if (!StringUtils.hasText(globalNumber)) {
      throw new TelephonyException(
          null, "Brak skonfigurowanego numeru Twilio (twilio.phone-number) " +
                "ani per-tenant (config.twilio_phone_number)");
    }
    log.debug("[TwilioAdapter] Używam globalnego numeru Twilio: tenantId={}", tenantId);
    return globalNumber;
  }

  // =========================================================================
  // Per-tenant TwilioRestClient – cache + fallback
  // =========================================================================

  /**
   * Zwraca TwilioRestClient dla danego tenanta – per-tenant lub globalny fallback.
   * Wynik jest cache'owany w Caffeine (max 100 wpisów, TTL 15 min).
   */
  private TwilioRestClient resolveRestClient(UUID tenantId) {
    if (tenantId == null) {
      return buildGlobalClient();
    }
    // Atomic load: Caffeine runs the loader under the key's lock and invalidate(key) waits for it, so an
    // invalidation arriving during the load (config read before the commit) cannot be overwritten by a late put
    // of the old client (BE-179). The loader only reads the config and builds the client, no remote calls.
    return clientCache.get(tenantId, id -> buildClientForTenant(id, null));
  }

  private TwilioRestClient buildClientForTenant(UUID tenantId, com.twilio.http.HttpClient http) {
    try {
      Optional<TenantTwilioConfigDecrypted> configOpt =
              tenantTwilioConfigService.getDecryptedConfig(tenantId);
      if (configOpt.isPresent()) {
        TenantTwilioConfigDecrypted cfg = configOpt.get();
        if (StringUtils.hasText(cfg.apiKeySid()) && StringUtils.hasText(cfg.apiKeySecret())
                && StringUtils.hasText(cfg.accountSid())) {
          log.debug("[Twilio] tenant={} używa per-tenant konfiguracji (API key)", tenantId);
          return withHttp(new TwilioRestClient.Builder(cfg.apiKeySid(), cfg.apiKeySecret())
                  .accountSid(cfg.accountSid()), http).build();
        }
        if (StringUtils.hasText(cfg.accountSid()) && StringUtils.hasText(cfg.authToken())) {
          log.debug("[Twilio] tenant={} używa per-tenant konfiguracji (authToken)", tenantId);
          return withHttp(new TwilioRestClient.Builder(cfg.accountSid(), cfg.authToken()), http).build();
        }
      }
    } catch (Exception e) {
      log.warn("[Twilio] Błąd pobrania per-tenant config dla tenant={}: {} – fallback do globalnej konfiguracji",
              tenantId, TwilioErrors.describe(e));
    }
    log.debug("[Twilio] tenant={} używa globalnej konfiguracji", tenantId);
    return buildGlobalClient(http);
  }

  /** Sets a custom HTTP client only when given (null = the SDK default used by every other call). */
  private static TwilioRestClient.Builder withHttp(TwilioRestClient.Builder builder, com.twilio.http.HttpClient http) {
    return http == null ? builder : builder.httpClient(http);
  }

  private TwilioRestClient buildGlobalClient() {
    return buildGlobalClient(null);
  }

  private TwilioRestClient buildGlobalClient(com.twilio.http.HttpClient http) {
    if (StringUtils.hasText(twilioProperties.getApiKeySid())
            && StringUtils.hasText(twilioProperties.getApiKeySecret())) {
      return withHttp(new TwilioRestClient.Builder(
              twilioProperties.getApiKeySid(),
              twilioProperties.getApiKeySecret())
              .accountSid(twilioProperties.getAccountSid()), http).build();
    }
    return withHttp(new TwilioRestClient.Builder(
            twilioProperties.getAccountSid(),
            twilioProperties.getAuthToken()), http).build();
  }

  /**
   * Zwraca accountSid dla tenanta (per-tenant lub globalny fallback).
   * Używany do budowania URL nagrań i TwiML callbacków.
   */
  public String resolveAccountSid(UUID tenantId) {
    if (tenantId != null) {
      try {
        Optional<TenantTwilioConfigDecrypted> cfg =
                tenantTwilioConfigService.getDecryptedConfig(tenantId);
        if (cfg.isPresent() && StringUtils.hasText(cfg.get().accountSid())) {
          return cfg.get().accountSid();
        }
      } catch (Exception e) {
        log.warn("[Twilio] Błąd odczytu per-tenant accountSid dla tenant={} – fallback: {}",
                tenantId, TwilioErrors.describe(e));
      }
    }
    return twilioProperties.getAccountSid();
  }

  /**
   * Inwaliduje lokalnie cache TwilioRestClient po zmianie konfiguracji tenanta - dopiero po commicie
   * transakcji zapisu (wcześniej równoległe żądanie mogłoby odbudować klienta na starych poświadczeniach).
   * Pozostałe instancje dostają unieważnienie przez Redis pub/sub (BE-179), por. {@link #invalidateClient}.
   * Lokalne unieważnienie nie zależy od Redis, więc działa także przy jego awarii.
   */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onTwilioConfigChanged(TwilioConfigChangedEvent event) {
    invalidateClient(event.tenantId());
  }

  /** Usuwa klienta tenanta z cache lokalnego (idempotentne; wołane też z kanału Redis pub/sub). */
  void invalidateClient(UUID tenantId) {
    if (clientCache != null) {
      clientCache.invalidate(tenantId);
      log.info("[TwilioAdapter] Cache TwilioRestClient zinwalidowany dla tenant={}", tenantId);
    }
  }

  /** Opcjonalna szyna unieważnień (brak w testach jednostkowych) - subskrypcja w {@link #init()}. */
  @Autowired(required = false)
  public void setCacheInvalidationBus(CacheInvalidationBus cacheInvalidationBus) {
    this.cacheInvalidationBus = cacheInvalidationBus;
  }

  private String buildStatusCallbackUrl(UUID tenantId) {
    String base = buildRawWebhookBaseUrl(tenantId);
    if (base == null) return null;
    if (tenantId != null && !base.contains("tenantId=")) {
      String separator = base.contains("?") ? "&" : "?";
      return base + separator + "tenantId=" + tenantId;
    }
    return base;
  }

  /**
   * Zwraca bazowy URL webhooka Twilio BEZ doklejonego query param {@code tenantId}.
   * Używany gdy caller sam buduje sub-ścieżkę (np. /recording, /conference).
   */
  private String buildRawWebhookBaseUrl(UUID tenantId) {
    if (tenantId != null && twilioProperties.isPerTenantCallbackUrlEnabled()) {
      try {
        String perTenantUrl = tenantService.findTenantEntity(tenantId)
            .map(Tenant::getTwilioStatusCallbackUrl)
            .orElse(null);
        if (StringUtils.hasText(perTenantUrl)) {
          log.debug("[TwilioAdapter] Używam per-tenant callback URL: tenantId={}", tenantId);
          // Strip query string so callers can append their own sub-paths cleanly
          return stripQueryAndTrailingSlash(perTenantUrl);
        }
      } catch (Exception e) {
        log.warn("[TwilioAdapter] Błąd odczytu per-tenant callback URL dla tenantId={}: {} – " +
                 "fallback do konfiguracji globalnej", tenantId, TwilioErrors.describe(e));
      }
    }
    String globalUrl = twilioProperties.getStatusCallbackUrl();
    if (!StringUtils.hasText(globalUrl)) return null;
    return stripQueryAndTrailingSlash(globalUrl);
  }

  private static String stripQueryAndTrailingSlash(String url) {
    int q = url.indexOf('?');
    return StringUtils.trimTrailingCharacter(q >= 0 ? url.substring(0, q) : url, '/');
  }

  /**
   * Mapuje status Twilio (string z API lub webhooka) na domenowy {@link CallSession.CallStatus}.
   *
   * <p>Statusy Twilio: {@code queued}, {@code initiated}, {@code ringing},
   * {@code in-progress}, {@code completed}, {@code busy}, {@code failed},
   * {@code no-answer}, {@code canceled}.
   */
  public CallSession.CallStatus mapTwilioStatus(Object twilioStatus) {
    if (twilioStatus == null) {
      return CallSession.CallStatus.RINGING;
    }

    String status = twilioStatus.toString().toLowerCase();
    return switch (status) {
      case "queued", "initiated" -> CallSession.CallStatus.RINGING;
      case "ringing" -> CallSession.CallStatus.RINGING;
      case "in-progress" -> CallSession.CallStatus.ACTIVE;
      case "completed", "busy",
           "failed", "no-answer",
           "canceled" -> CallSession.CallStatus.ENDED;
      default -> {
        log.warn("[TwilioAdapter] Nieznany status Twilio: '{}' – mapuję na RINGING", status);
        yield CallSession.CallStatus.RINGING;
      }
    };
  }

  /**
   * Mapuje status Twilio na typ eventu domenowego do publikacji na RabbitMQ.
   *
   * <p>Dla połączeń wychodzących (isOutbound=true) statusy ringing/initiated zwracają
   * {@code null} – kierunek OUTBOUND został już opublikowany przez {@code initiateCall}
   * przez {@code publishOutbound}. Ponowna publikacja CALL_INCOMING lub CALL_OUTBOUND
   * byłaby duplikatem i myliłaby frontend (np. wyświetlanie podwójnej karty).
   *
   * @param callStatus status Twilio
   * @param isOutbound true gdy połączenie wychodzące (sesja istniała przed webhookiem)
   * @return typ eventu lub {@code null} gdy status nie generuje eventu
   */
  private CallEvent.EventType mapTwilioStatusToEventType(String callStatus, boolean isOutbound) {
    if (callStatus == null)
      return null;

    return switch (callStatus.toLowerCase()) {
      case "ringing", "initiated", "queued" ->
          // Dla outbound – event CALL_OUTBOUND już opublikowany przez initiateCall; nie duplikuj.
          // Dla inbound – publikuj CALL_INCOMING aby frontend wyświetlił dzwonek.
          isOutbound ? null : CallEvent.EventType.CALL_INCOMING;
      case "in-progress" -> CallEvent.EventType.CALL_ANSWERED;
      case "completed", "busy",
           "failed", "no-answer",
           "canceled" -> CallEvent.EventType.CALL_HANGUP;
      default -> null;
    };
  }

  private void publishWebhookEvent(CallEvent.EventType eventType, String callSid,
      UUID tenantId, UUID agentId,
      String from, String to, UUID contactId, String callStatus) {
    switch (eventType) {
      case CALL_INCOMING -> eventPublisher.publishIncoming(callSid, contactId, tenantId, agentId, from, to);
      case CALL_ANSWERED -> eventPublisher.publishAnswered(callSid, tenantId, agentId, from, to);
      case CALL_HANGUP -> eventPublisher.publishHangup(callSid, contactId, tenantId, agentId, from, to, callStatus);
      default -> log.debug("[TwilioAdapter] Brak publikacji dla eventType={}", eventType);
    }
  }

  /**
   * Creates a contact record in the database for an outbound (dialer-initiated) Twilio call.
   *
   * <p>Called by {@link #initiateCall} BEFORE the Twilio API call, so that the contactId
   * is immediately available in the {@link CallSession}. This is critical for:
   * <ul>
   *   <li>Naming the Twilio Conference correctly ({@code contact-{contactId}}).</li>
   *   <li>Allowing {@link #dialAgentIntoConference} to join the right conference when the
   *       customer answers.</li>
   *   <li>Giving the agent desktop the contactId needed to save a disposition via
   *       {@code PATCH /api/contacts/{contactId}/disposition}.</li>
   * </ul>
   *
   * <p>Direction is set to {@code OUTBOUND}; status starts as {@code QUEUED} (dialing).
   * The {@code callSid} is stored atomically in {@code channelMetadata.sip_call_id} during INSERT,
   * eliminating the race condition where a StatusCallback could arrive before back-fill.
   *
   * <p>On DB error: logs ERROR and returns {@code null}. The call is not blocked, but
   * the agent will not be able to save a disposition for this contact.
   *
   * @param tenantId UUID of the tenant
   * @param from     outbound number (Twilio phone number, the "from" side)
   * @param to       customer's number (the "to" side)
   * @param agentId  UUID of the agent assigned to the call
   * @param callSid  Twilio Call SID obtained from Twilio API before calling this method
   * @return UUID of the newly created contact record, or null on DB error
   */
  private UUID persistOutboundContact(UUID tenantId, String from, String to, UUID agentId, UUID campaignId, UUID callbackId, String callSid, UUID preGeneratedContactId) {
    try {
      // Use the pre-generated contactId so the conference name in TwiML ("contact-{contactId}")
      // matches the name used in dialAgentIntoConference() — both sides join the same conference.
      UUID contactId = preGeneratedContactId;
      Instant now = Instant.now();

      HashMap<String, Object> metadata = new HashMap<>();
      // callSid is now known at insert time — set atomically to avoid back-fill race condition
      if (callSid != null) {
        metadata.put("sip_call_id", callSid);
      }

      TenantContext.Snapshot snapshot = TenantContext.snapshot();
      try {
        TenantContext.setTenantId(tenantId);
        // Lookup customer by destination phone number for outbound calls
        UUID customerId = resolveCustomerId(to, tenantId);

        Contact contact = Contact.builder()
            .contactId(contactId)
            .tenantId(tenantId)
            .customerId(customerId)
            .agentId(agentId)
            .campaignId(campaignId) // UUID kampanii wychodzących – null dla połączeń ad-hoc
            .callbackId(callbackId) // UUID oddzwonienia – null gdy połączenie nie jest callbackiem
            .channel("PHONE")
            .direction("OUTBOUND")
            .status("QUEUED")
            .remoteAddress(to)
            .queuedAt(now)
            .startedAt(now)
            .channelMetadata(metadata)
            .build();

        contactService.insertContact(contact);
      } finally {
        TenantContext.clear();
        TenantContext.restore(snapshot);
      }

      log.debug("[TwilioAdapter] Rekord contact OUTBOUND utworzony: contactId={}, to={}, campaignId={}, tenant={}",
          contactId, PhoneMasking.mask(to), campaignId, tenantId);

      return contactId;

    } catch (Exception e) {
      log.error("[TwilioAdapter] Błąd tworzenia rekordu contact OUTBOUND dla to={}, tenant={}: {}. " +
                "Agent nie będzie mógł zapisać dyspozycji.",
          PhoneMasking.mask(to), tenantId, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      return null;
    }
  }

  /**
   * Creates a contact record in the database for an incoming Twilio call.
   *
   * <p>Analogous to {@link MockTelephonyAdapter#persistMockContact}.
   * The returned UUID is stored in the {@link CallSession} and sent to the frontend
   * via WebSocket as {@code contactId}, enabling {@code PATCH /api/contacts/{contactId}/disposition}.
   *
   * <p>On DB error: logs ERROR and returns {@code null} – the call is not blocked,
   * but the frontend will receive the Twilio Call SID instead of a UUID,
   * causing 422 when the agent tries to save a disposition.
   *
   * @param tenantId UUID of the tenant
   * @param from     caller number (CLI)
   * @param to       called number (Twilio phone number)
   * @param callSid  Twilio Call SID – stored in channelMetadata.sip_call_id
   * @return UUID of the newly created contact record, or null on DB error
   */
  private UUID persistContact(UUID tenantId, String from, String to, String callSid) {
    try {
      UUID contactId;

      HashMap<String, Object> metadata = new HashMap<>();
      metadata.put("sip_call_id", callSid);

      // Twilio webhooks hit a public endpoint — TenantFilter does not set TenantContext.
      // ContactService.insertContact() calls assertSameTenant() which reads TenantContext from
      // ThreadLocal and throws IllegalStateException when it is empty.
      // Solution: temporarily populate TenantContext for the duration of the DB write,
      // then restore the previous state (empty snapshot) in the finally block.
      // resolveCustomerId must also run inside this block so RLS is active during the lookup.
      TenantContext.Snapshot snapshot = TenantContext.snapshot();
      try {
        TenantContext.setTenantId(tenantId);
        // Lookup customer by caller phone number to link the contact to a customer profile
        UUID customerId = resolveCustomerId(from, tenantId);

        // BE-317: the same idempotent creation as the /voice webhook (advisory lock on tenant + CallSid, lookup,
        // then insert). The status callback can race with a /voice that has not committed its contact yet; without
        // the shared lock both would insert one and the call would end up with two contacts.
        CreateContactRequest request = new CreateContactRequest(
            customerId, null, null, null, "PHONE", "INBOUND", from, null, metadata, null);
        contactId = contactService.createContactForCall(request, tenantId, false, callSid).contact().contactId();
      } finally {
        TenantContext.clear();
        TenantContext.restore(snapshot);
      }

      log.debug("[TwilioAdapter] Rekord contact utworzony: contactId={}, callSid={}, tenant={}",
          contactId, callSid, tenantId);

      return contactId;

    } catch (Exception e) {
      log.error("[TwilioAdapter] Błąd tworzenia rekordu contact dla callSid={}: {}. " +
                "Frontend otrzyma callSid zamiast UUID – setDisposition zwróci 422.",
          callSid, TwilioErrors.describe(e), TwilioErrors.scrub(e));
      return null;
    }
  }

  /**
   * Looks up the customer UUID by caller phone number.
   *
   * <p>Defensive – returns {@code null} on any error so that the call is never blocked
   * by a failed customer lookup.
   *
   * @param phoneNumber caller CLI
   * @param tenantId    tenant UUID
   * @return customer UUID or null if not found / lookup failed
   */
  private UUID resolveCustomerId(String phoneNumber, UUID tenantId) {
    if (phoneNumber == null || phoneNumber.isBlank()) {
      log.debug("[TwilioAdapter] Pominięto lookup klienta – pusty numer telefonu");
      return null;
    }
    try {
      return customerService.findByPhoneNumber(phoneNumber, tenantId)
          .map(Customer::getCustomerId)
          .orElseGet(() -> {
            log.debug("[TwilioAdapter] Klient nie znaleziony dla phone={}, tenant={} – customerId=null",
                PhoneMasking.mask(phoneNumber), tenantId);
            return null;
          });
    } catch (Exception e) {
      log.debug("[TwilioAdapter] Błąd lookup klienta dla phone={}, tenant={}: {} – kontynuuję bez customerId",
          PhoneMasking.mask(phoneNumber), tenantId, TwilioErrors.describe(e));
      return null;
    }
  }

  /**
   * Ustawia StatusCallbackEvent dla numeru przychodzącego przez bezpośrednie wywołanie
   * Twilio REST API. SDK 10.x nie udostępnia tej opcji przez {@code IncomingPhoneNumberUpdater},
   * dlatego używamy {@link java.net.http.HttpClient} z Basic Auth (accountSid:authToken).
   *
   * <p>Eventy: initiated, ringing, answered, completed, canceled.
   * {@code canceled} jest kluczowy – Twilio wysyła go gdy klient rozłączy się w trakcie
   * oczekiwania w kolejce (przed odpowiedzią agenta), co pozwala ustawić status ABANDONED.
   */
  private void setStatusCallbackEvents(String phoneNumberSid, String callbackUrl, UUID tenantId) {
    try {
      String accountSid = resolveAccountSid(tenantId);
      String authToken;
      try {
        Optional<TenantTwilioConfigDecrypted> cfg =
                tenantTwilioConfigService.getDecryptedConfig(tenantId);
        authToken = cfg.isPresent() && StringUtils.hasText(cfg.get().authToken())
                ? cfg.get().authToken()
                : twilioProperties.getAuthToken();
      } catch (Exception e) {
        log.warn("[Twilio] Błąd pobrania authToken per-tenant dla setStatusCallbackEvents, tenant={} – fallback", tenantId);
        authToken = twilioProperties.getAuthToken();
      }

      String body = "StatusCallback=" + java.net.URLEncoder.encode(callbackUrl, java.nio.charset.StandardCharsets.UTF_8)
          + "&StatusCallbackMethod=POST"
          + "&StatusCallbackEvent=initiated"
          + "&StatusCallbackEvent=ringing"
          + "&StatusCallbackEvent=answered"
          + "&StatusCallbackEvent=completed"
          + "&StatusCallbackEvent=canceled";

      String credentials = java.util.Base64.getEncoder()
          .encodeToString((accountSid + ":" + authToken).getBytes(java.nio.charset.StandardCharsets.UTF_8));

      java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
          .uri(URI.create("https://api.twilio.com/2010-04-01/Accounts/" + accountSid
              + "/IncomingPhoneNumbers/" + phoneNumberSid + ".json"))
          .header("Authorization", "Basic " + credentials)
          .header("Content-Type", "application/x-www-form-urlencoded")
          .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body))
          .build();

      java.net.http.HttpResponse<String> response = httpClient
          .send(request, java.net.http.HttpResponse.BodyHandlers.ofString());

      if (response.statusCode() == 200) {
        log.debug("[TwilioAdapter] StatusCallbackEvent skonfigurowany dla SID {}", maskSid(phoneNumberSid));
      } else {
        // BE-469: only Twilio's numeric error code; the body may quote the phone number
        log.warn("[TwilioAdapter] Nieoczekiwany status HTTP {} przy ustawianiu StatusCallbackEvent dla SID {}, errorCode={}",
            response.statusCode(), maskSid(phoneNumberSid), twilioErrorCode(response.body()));
      }
    } catch (Exception e) {
      log.warn("[TwilioAdapter] Błąd przy ustawianiu StatusCallbackEvent dla SID {}: {}",
          maskSid(phoneNumberSid), TwilioErrors.describe(e));
    }
  }

  private static String twilioErrorCode(String body) {
    java.util.regex.Matcher matcher = TWILIO_ERROR_CODE.matcher(body == null ? "" : body);
    return matcher.find() ? matcher.group(1) : "unknown";
  }

  /**
   * Maskuje SID do logów (pokazuje pierwsze 8 znaków + "...").
   */
  private String maskSid(String sid) {
    if (sid == null || sid.length() <= 8)
      return "***";
    return sid.substring(0, 8) + "...";
  }

  /**
   * Wykonuje operację z maksymalnie 3 próbami i opóźnieniem wykładniczym między próbami.
   *
   * <p>Stosowany wyłącznie dla krytycznych wywołań Twilio REST API (np. {@link #dialAgentIntoConference}),
   * gdzie przejściowy błąd sieci mógłby spowodować brak audio między klientem a agentem.
   * Opóźnienie między próbami: 1s po 1. próbie, 2s po 2. próbie (1000ms * attempt).
   *
   * @param operationName  nazwa operacji do logów
   * @param operation      operacja do wykonania
   * @param <T>            typ wartości zwracanej
   * @return wynik operacji
   * @throws Exception ostatni wyjątek gdy wszystkie 3 próby się nie powiodły
   */
  private <T> T executeWithRetry(String operationName, java.util.concurrent.Callable<T> operation) throws Exception {
    Exception lastException = null;
    for (int attempt = 1; attempt <= 3; attempt++) {
      try {
        return operation.call();
      } catch (Exception e) {
        lastException = e;
        log.warn("[TwilioAdapter] {} — próba {}/3 nieudana: {}", operationName, attempt, TwilioErrors.describe(e));
        if (attempt < 3) Thread.sleep(1000L * attempt);
      }
    }
    throw lastException;
  }
}
