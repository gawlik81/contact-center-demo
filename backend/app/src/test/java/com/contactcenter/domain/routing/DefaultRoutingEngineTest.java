package com.contactcenter.domain.routing;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Testy jednostkowe dla {@link DefaultRoutingEngine}.
 *
 * <p>Weryfikuje każdą strategię routingu i scenariusze brzegowe
 * bez rzeczywistego połączenia z Redis ani bazą danych.
 *
 * <p>Podejście: spy na {@link DefaultRoutingEngine} – nadpisujemy {@code scanAvailableAgents}
 * aby ominąć niskopoziomową warstwę Redis SCAN (ScanOptions/Cursor) i skupić się
 * na logice wyboru agenta.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DefaultRoutingEngine – strategie routingu")
class DefaultRoutingEngineTest {

    private static final UUID TENANT_ID  = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID QUEUE_ID   = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID AGENT_A    = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID AGENT_B    = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID AGENT_C    = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOps;

    @Mock
    private UserService userService;

    @Mock
    private ContactService contactService;

    @Mock
    private com.contactcenter.domain.mobiledevice.MobileDeviceService mobileDevices;

    /**
     * Spy na silniku – pozwala nadpisać scanAvailableAgents.
     *
     * <p>Nie tworzymy go w @BeforeEach bo spy musi być tworzony po zainicjowaniu
     * wszystkich pól @Mock przez Mockito (co dzieje się przed @BeforeEach).
     */
    private DefaultRoutingEngine engine;

    /** Engine call without a shared voice-load snapshot (the engine probes on every call). */
    private Optional<RoutingResult> find(RoutingRequest request) {
        return engine.findBestAgent(request, null);
    }

    @BeforeEach
    void setUp() {
        DefaultRoutingEngine realEngine = new DefaultRoutingEngine(redisTemplate, userService, contactService,
                new AgentChannelEligibility(mobileDevices, new io.micrometer.core.instrument.simple.SimpleMeterRegistry()));
        engine = spy(realEngine);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
    }

    // =========================================================================
    // Testy FIRST_AVAILABLE
    // =========================================================================

    @Nested
    @DisplayName("FIRST_AVAILABLE")
    class FirstAvailable {

        @Test
        @DisplayName("powinien zwrócić pierwszego dostępnego agenta tenanta")
        void shouldReturnFirstAvailableAgent() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            // deterministycznie: AGENT_A < AGENT_B w string sort
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
            assertThat(result.get().strategy()).isEqualTo("FIRST_AVAILABLE");
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("powinien zwrócić empty gdy brak agentów")
        void shouldReturnEmptyWhenNoAgentsAvailable() {
            stubScan(TENANT_ID, List.of());

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("powinien pomijać agentów z innego tenanta")
        void shouldIgnoreAgentsFromOtherTenant() {
            // Scan zwraca tylko agenta należącego do TENANT_ID
            stubScan(TENANT_ID, List.of(AGENT_A));

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
        }
    }

    // =========================================================================
    // Testy ROUND_ROBIN
    // =========================================================================

    @Nested
    @DisplayName("ROUND_ROBIN")
    class RoundRobin {

        @Test
        @DisplayName("powinien rotować między agentami zgodnie z licznikiem Redis")
        void shouldRotateAgentsBasedOnRedisCounter() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B, AGENT_C));

            // Agenci posortowani: AGENT_A < AGENT_B < AGENT_C (UUID string sort)
            // Counter=1 → index=(1-1)%3=0 → AGENT_A
            String counterKey = DefaultRoutingEngine.ROUND_ROBIN_COUNTER_PREFIX + QUEUE_ID;
            when(valueOps.increment(counterKey)).thenReturn(1L);

            RoutingRequest request = buildRequest("ROUND_ROBIN", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
            assertThat(result.get().strategy()).isEqualTo("ROUND_ROBIN");
        }

        @Test
        @DisplayName("powinien wybrać drugiego agenta gdy counter=2")
        void shouldSelectSecondAgentWhenCounterIsTwo() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            String counterKey = DefaultRoutingEngine.ROUND_ROBIN_COUNTER_PREFIX + QUEUE_ID;
            // Counter=2 → index=(2-1)%2=1 → AGENT_B
            when(valueOps.increment(counterKey)).thenReturn(2L);

            RoutingRequest request = buildRequest("ROUND_ROBIN", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
        }

        @Test
        @DisplayName("powinien wrócić do pierwszego agenta po pełnej rotacji")
        void shouldWrapAroundAfterFullRotation() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            String counterKey = DefaultRoutingEngine.ROUND_ROBIN_COUNTER_PREFIX + QUEUE_ID;
            // Counter=3 → index=(3-1)%2=0 → AGENT_A
            when(valueOps.increment(counterKey)).thenReturn(3L);

            RoutingRequest request = buildRequest("ROUND_ROBIN", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
        }

        @Test
        @DisplayName("powinien zwrócić empty gdy brak agentów")
        void shouldReturnEmptyWhenNoAgents() {
            stubScan(TENANT_ID, List.of());

            RoutingRequest request = buildRequest("ROUND_ROBIN", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isEmpty();
        }
    }

    // =========================================================================
    // Testy SKILL_BASED
    // =========================================================================

    @Nested
    @DisplayName("SKILL_BASED")
    class SkillBased {

        @Test
        @DisplayName("powinien wybrać agenta z wymaganymi skills")
        void shouldSelectAgentWithRequiredSkills() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            // AGENT_A ma skills, AGENT_B nie
            stubAgentSkills(AGENT_A, List.of("SALES", "BILLING"));
            stubAgentSkills(AGENT_B, List.of("TECH_SUPPORT"));

            // Batch query – AGENT_A kwalifikowany, 0 kontaktów
            stubBatchContactCount(TENANT_ID, List.of(AGENT_A), new long[]{0L});

            RoutingRequest request = buildRequest("SKILL_BASED", List.of("SALES"), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
            assertThat(result.get().strategy()).isEqualTo("SKILL_BASED");
        }

        @Test
        @DisplayName("powinien pominąć agenta bez wymaganych skills")
        void shouldSkipAgentWithoutRequiredSkills() {
            stubScan(TENANT_ID, List.of(AGENT_A));

            stubAgentSkills(AGENT_A, List.of("TECH_SUPPORT"));

            RoutingRequest request = buildRequest("SKILL_BASED", List.of("SALES"), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("powinien wybrać agenta z mniejszą liczbą aktywnych kontaktów (batch query)")
        void shouldSelectAgentWithLeastActiveContacts() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            stubAgentSkills(AGENT_A, List.of("SALES"));
            stubAgentSkills(AGENT_B, List.of("SALES"));

            // Batch query – AGENT_A=2 kontakty, AGENT_B=0 kontaktów
            stubBatchContactCount(TENANT_ID, List.of(AGENT_A, AGENT_B), new long[]{2L, 0L});

            RoutingRequest request = buildRequest("SKILL_BASED", List.of("SALES"), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
        }

        @Test
        @DisplayName("powinien wybrać agenta gdy brak wymaganych skills (bez filtrowania)")
        void shouldSelectAnyAgentWhenNoSkillsRequired() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            // Batch query – AGENT_A=0 kontaktów, AGENT_B=1 kontakt
            stubBatchContactCount(TENANT_ID, List.of(AGENT_A, AGENT_B), new long[]{0L, 1L});

            RoutingRequest request = buildRequest("SKILL_BASED", List.of(), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
        }

        @Test
        @DisplayName("powinien zwrócić empty gdy brak agentów z wymaganymi skills")
        void shouldReturnEmptyWhenNoAgentHasRequiredSkills() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            stubAgentSkills(AGENT_A, List.of());
            stubAgentSkills(AGENT_B, List.of("TECH_SUPPORT"));

            RoutingRequest request = buildRequest("SKILL_BASED", List.of("SALES", "BILLING"), null);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isEmpty();
        }
    }

    // =========================================================================
    // Testy Sticky Agent
    // =========================================================================

    @Nested
    @DisplayName("Sticky Agent")
    class StickyAgent {

        @Test
        @DisplayName("powinien wybrać preferowanego agenta gdy jest dostępny")
        void shouldSelectPreferredAgentWhenAvailable() {
            stubStickySession(AGENT_A, TENANT_ID, "AVAILABLE");
            lenient().when(userService.findAgentByIdAndTenantId(AGENT_A, TENANT_ID))
                    .thenReturn(Optional.of(buildAgent(AGENT_A, List.of("SALES"))));

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of("SALES"), AGENT_A);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
            assertThat(result.get().isSticky()).isTrue();
            assertThat(result.get().strategy()).isEqualTo("STICKY");
        }

        @Test
        @DisplayName("powinien użyć fallback strategii gdy sticky agent jest BUSY")
        void shouldFallbackWhenPreferredAgentIsBusy() {
            stubStickySession(AGENT_A, TENANT_ID, "BUSY");
            stubScan(TENANT_ID, List.of(AGENT_B));

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), AGENT_A);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("powinien użyć fallback gdy sticky agent nie ma sesji w Redis")
        void shouldFallbackWhenPreferredAgentHasNoSession() {
            when(valueOps.get(DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + AGENT_A)).thenReturn(null);
            stubScan(TENANT_ID, List.of(AGENT_B));

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), AGENT_A);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("powinien pominąć sticky agenta gdy nie ma wymaganych skills")
        void shouldSkipStickyAgentWhenMissingRequiredSkills() {
            stubStickySession(AGENT_A, TENANT_ID, "AVAILABLE");
            when(userService.findAgentByIdAndTenantId(AGENT_A, TENANT_ID))
                    .thenReturn(Optional.of(buildAgent(AGENT_A, List.of("TECH_SUPPORT"))));

            stubScan(TENANT_ID, List.of(AGENT_B));
            stubAgentSkills(AGENT_B, List.of("SALES"));
            // Batch query zamiast N+1
            stubBatchContactCount(TENANT_ID, List.of(AGENT_B), new long[]{0L});

            RoutingRequest request = buildRequest("SKILL_BASED", List.of("SALES"), AGENT_A);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("powinien zwrócić empty gdy sticky i fallback nie mają agentów")
        void shouldReturnEmptyWhenStickyAndFallbackHaveNoAgents() {
            stubStickySession(AGENT_A, TENANT_ID, "BREAK");
            stubScan(TENANT_ID, List.of());

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), AGENT_A);
            Optional<RoutingResult> result = find(request);

            assertThat(result).isEmpty();
        }
    }

    // =========================================================================
    // Testy parseSessionData
    // =========================================================================

    @Nested
    @DisplayName("parseSessionData")
    class ParseSessionData {

        @Test
        @DisplayName("powinien sparsować mapę sesji agenta")
        void shouldParseValidSessionMap() {
            Map<String, Object> sessionMap = Map.of(
                    "tenantId", TENANT_ID.toString(),
                    "userId", AGENT_A.toString(),
                    "status", "AVAILABLE"
            );

            AgentSessionData result = engine.parseSessionData(
                    DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + AGENT_A, sessionMap);

            assertThat(result).isNotNull();
            assertThat(result.agentId()).isEqualTo(AGENT_A);
            assertThat(result.tenantId()).isEqualTo(TENANT_ID);
            assertThat(result.status()).isEqualTo("AVAILABLE");
        }

        @Test
        @DisplayName("powinien zwrócić null dla niekompletnej mapy")
        void shouldReturnNullForIncompleteMap() {
            Map<String, Object> sessionMap = Map.of("status", "AVAILABLE");

            AgentSessionData result = engine.parseSessionData(
                    DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + AGENT_A, sessionMap);

            assertThat(result).isNull();
        }
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * Stub na metodę scanAvailableAgents (package-private, spy umożliwia nadpisanie).
     *
     * <p>Zamiast mockować niskopoziomowy Redis SCAN (ScanOptions/Cursor),
     * nadpisujemy bezpośrednio metodę która zwraca listę agentów.
     * To upraszcza testy i skupia je na logice wyboru agenta.
     */
    private void stubScan(UUID tenantId, List<UUID> agentIds) {
        List<AgentSessionData> sessions = agentIds.stream()
                .map(id -> new AgentSessionData(id, tenantId, "AVAILABLE"))
                .toList();
        doReturn(sessions).when(engine).scanAvailableAgents(tenantId);
    }

    /**
     * Stub sesji sticky agenta bezpośrednio przez valueOps.get.
     */
    private void stubStickySession(UUID agentId, UUID tenantId, String status) {
        String key = DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + agentId;
        Map<String, Object> session = new HashMap<>();
        session.put("tenantId", tenantId.toString());
        session.put("userId", agentId.toString());
        session.put("status", status);
        when(valueOps.get(key)).thenReturn(session);
    }

    /**
     * Stub skills agenta w bazie danych.
     */
    private void stubAgentSkills(UUID agentId, List<String> skills) {
        lenient().when(userService.findAgentByIdAndTenantId(agentId, TENANT_ID))
                .thenReturn(Optional.of(buildAgent(agentId, skills)));
    }

    /**
     * Stub batch query aktywnych kontaktów per agent.
     *
     * <p>Przygotowuje wynik {@link com.contactcenter.domain.user.UserService#countActiveContactsByAgentIds}
     * jako listę par [agentId, count]. Kolejność agentIds i counts musi się zgadzać.
     *
     * @param tenantId  UUID tenanta
     * @param agentIds  lista agentów (musi zgadzać się z kandydatami po filtrowaniu skills)
     * @param counts    liczby kontaktów w tej samej kolejności co agentIds
     */
    private void stubBatchContactCount(UUID tenantId, List<UUID> agentIds, long[] counts) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < agentIds.size(); i++) {
            rows.add(new Object[]{agentIds.get(i).toString(), counts[i]});
        }
        lenient().when(userService.countActiveContactsByAgentIds(eq(tenantId), anyList()))
                .thenReturn(rows);
    }

    private AppUser buildAgent(UUID agentId, List<String> skills) {
        return AppUser.builder()
                .id(agentId)
                .tenantId(TENANT_ID)
                .skills(new ArrayList<>(skills))
                .build();
    }

    // =========================================================================
    // BE-156: limit otwartych kontaktow async agenta w kolejce
    // =========================================================================

    @Nested
    @DisplayName("Limit kontaktow async na agenta - BE-156")
    class AsyncLimit {

        private RoutingRequest limited(String strategy, String channel, UUID preferred, Integer limit) {
            return new RoutingRequest(TENANT_ID, QUEUE_ID, strategy, List.of(), preferred, channel, null,
                    Set.of(), limit);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"FIRST_AVAILABLE", "ROUND_ROBIN", "SKILL_BASED"})
        @DisplayName("agent na limicie nie dostaje kontaktu - wybierany jest agent ponizej limitu")
        void agentAtLimitIsSkippedInEveryStrategy(String strategy) {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            lenient().when(userService.countActiveContactsByAgentIds(eq(TENANT_ID), anyList())).thenReturn(List.of());
            when(contactService.countOpenAsyncContactsByAgents(eq(TENANT_ID), eq(QUEUE_ID), anyList()))
                    .thenReturn(Map.of(AGENT_A, 2L, AGENT_B, 1L));

            Optional<RoutingResult> result = find(limited(strategy, "EMAIL", null, 2));

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"FIRST_AVAILABLE", "ROUND_ROBIN", "SKILL_BASED"})
        @DisplayName("wszyscy agenci na limicie -> brak agenta (kontakt zostaje QUEUED)")
        void allAgentsAtLimitYieldsEmpty(String strategy) {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            when(contactService.countOpenAsyncContactsByAgents(eq(TENANT_ID), eq(QUEUE_ID), anyList()))
                    .thenReturn(Map.of(AGENT_A, 3L, AGENT_B, 5L));

            assertThat(find(limited(strategy, "SOCIAL_FACEBOOK", null, 3))).isEmpty();
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"FIRST_AVAILABLE", "ROUND_ROBIN", "SKILL_BASED"})
        @DisplayName("telefon (brak limitu w zadaniu): obciazenie async nie jest w ogole sprawdzane")
        void phoneIsNeverLimited(String strategy) {
            stubScan(TENANT_ID, List.of(AGENT_A));
            lenient().when(userService.countActiveContactsByAgentIds(eq(TENANT_ID), anyList())).thenReturn(List.of());

            Optional<RoutingResult> result = find(limited(strategy, "PHONE", null, null));

            assertThat(result).isPresent();
            verify(contactService, never()).countOpenAsyncContactsByAgents(any(), any(), anyList());
        }

        @Test
        @DisplayName("sticky agent na limicie jest pomijany, fallback na strategie")
        void stickyAgentAtLimitIsSkipped() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            when(valueOps.get(DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + AGENT_A))
                    .thenReturn(Map.of("tenantId", TENANT_ID.toString(), "userId", AGENT_A.toString(),
                            "status", "AVAILABLE"));
            when(contactService.countOpenAsyncContactsByAgents(eq(TENANT_ID), eq(QUEUE_ID), anyList()))
                    .thenReturn(Map.of(AGENT_A, 1L));

            Optional<RoutingResult> result =
                    find(limited("FIRST_AVAILABLE", "EMAIL", AGENT_A, 1));

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("ROUND_ROBIN: ponowne pytanie w tym samym przebiegu (retryRound) nie przesuwa licznika rotacji")
        void roundRobinRetryRoundDoesNotAdvanceCounter() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            String counterKey = DefaultRoutingEngine.ROUND_ROBIN_COUNTER_PREFIX + QUEUE_ID;
            when(valueOps.get(counterKey)).thenReturn(5L);
            RoutingRequest retry = new RoutingRequest(TENANT_ID, QUEUE_ID, "ROUND_ROBIN", List.of(), null, "EMAIL",
                    null, Set.of(), null, true);

            assertThat(find(retry)).isPresent();

            verify(valueOps, never()).increment(anyString());
        }

        @Test
        @DisplayName("blad zapytania o obciazenie: fail-open (atomowy zapis jest straznikiem)")
        void countFailureFailsOpen() {
            stubScan(TENANT_ID, List.of(AGENT_A));
            when(contactService.countOpenAsyncContactsByAgents(any(), any(), anyList()))
                    .thenThrow(new RuntimeException("db down"));

            assertThat(find(limited("FIRST_AVAILABLE", "EMAIL", null, 1))).isPresent();
        }
    }

    // =========================================================================
    // BE-230 S7: tani filtr wsadowy obciazenia glosowego
    // =========================================================================

    @Nested
    @DisplayName("Filtr obciazenia glosowego agentow - BE-230 S7")
    class VoiceLoadFilter {

        private RoutingRequest voice(String strategy, String channel, UUID preferred) {
            return new RoutingRequest(TENANT_ID, QUEUE_ID, strategy, List.of(), preferred, channel, null);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"FIRST_AVAILABLE", "ROUND_ROBIN", "SKILL_BASED"})
        @DisplayName("agent z polaczeniem glosowym / DIALING nie dostaje kontaktu PHONE - wybierany jest wolny (kazda strategia)")
        void busyAgentIsSkippedInEveryStrategy(String strategy) {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            lenient().when(userService.countActiveContactsByAgentIds(eq(TENANT_ID), anyList())).thenReturn(List.of());
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of(AGENT_A));

            Optional<RoutingResult> result = find(voice(strategy, "PHONE", null));

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
        }

        @Test
        @DisplayName("wszyscy kandydaci zajeci glosowo -> brak agenta bez zadnej proby zapisu (kontakt zostaje QUEUED)")
        void allCandidatesBusyYieldsEmpty() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection()))
                    .thenReturn(Set.of(AGENT_A, AGENT_B));

            assertThat(find(voice("FIRST_AVAILABLE", "PHONE", null))).isEmpty();
        }

        @Test
        @DisplayName("jedno zapytanie wsadowe dla wszystkich kandydatow (nie N+1)")
        void singleBatchQueryForAllCandidates() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B, AGENT_C));
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of());

            find(voice("FIRST_AVAILABLE", "PHONE", null));

            verify(contactService, times(1)).findAgentIdsWithVoiceLoad(eq(TENANT_ID),
                    argThat(ids -> ids.size() == 3));
        }

        @Test
        @DisplayName("kontakt legacy bez kanalu traktowany jak PHONE (filtr dziala)")
        void legacyContactWithoutChannelIsVoice() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of(AGENT_A));

            assertThat(find(voice("FIRST_AVAILABLE", null, null)).orElseThrow().agentId())
                    .isEqualTo(AGENT_B);
        }

        @Test
        @DisplayName("kontakt async (EMAIL/SOCIAL): obciazenie glosowe w ogole nie jest sprawdzane")
        void asyncContactIsNotFilteredByVoiceLoad() {
            stubScan(TENANT_ID, List.of(AGENT_A));

            assertThat(find(voice("FIRST_AVAILABLE", "EMAIL", null))).isPresent();
            assertThat(find(voice("FIRST_AVAILABLE", "SOCIAL_FACEBOOK", null))).isPresent();

            verify(contactService, never()).findAgentIdsWithVoiceLoad(any(), any());
        }

        @Test
        @DisplayName("sticky agent z polaczeniem glosowym jest pomijany, fallback na strategie")
        void stickyAgentWithVoiceLoadIsSkipped() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            when(valueOps.get(DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + AGENT_A))
                    .thenReturn(Map.of("tenantId", TENANT_ID.toString(), "userId", AGENT_A.toString(),
                            "status", "AVAILABLE"));
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of(AGENT_A));

            Optional<RoutingResult> result = find(voice("FIRST_AVAILABLE", "PHONE", AGENT_A));

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("blad zapytania: fail-open (blokada + re-check przy zapisie jest straznikiem)")
        void queryFailureFailsOpen() {
            stubScan(TENANT_ID, List.of(AGENT_A));
            when(contactService.findAgentIdsWithVoiceLoad(any(), anyCollection()))
                    .thenThrow(new RuntimeException("db down"));

            assertThat(find(voice("FIRST_AVAILABLE", "PHONE", null))).isPresent();
        }
    }

    private RoutingRequest buildRequest(String strategy, List<String> skills, UUID preferredAgentId) {
        // eligibleAgentIds=null → all_agents=TRUE (brak filtru)
        return new RoutingRequest(TENANT_ID, QUEUE_ID, strategy, skills, preferredAgentId, "VOICE", null);
    }

    private RoutingRequest buildRequestWithFilter(String strategy, List<String> skills,
                                                   UUID preferredAgentId, Set<UUID> eligibleAgentIds) {
        return new RoutingRequest(TENANT_ID, QUEUE_ID, strategy, skills, preferredAgentId, "VOICE",
                eligibleAgentIds);
    }

    // =========================================================================
    // Testy filtrowania eligibleAgentIds (BE-047)
    // =========================================================================

    @Nested
    @DisplayName("Filtrowanie eligibleAgentIds – BE-047")
    class EligibleAgentFilter {

        @Test
        @DisplayName("all_agents=TRUE (eligibleAgentIds=null) – wszyscy agenci są kandydatami")
        void allAgentsTrueNoFilterApplied() {
            // eligibleAgentIds=null → hasAgentFilter()=false → brak filtru
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B, AGENT_C));

            RoutingRequest request = buildRequest("FIRST_AVAILABLE", List.of(), null);
            // hasAgentFilter() musi być false
            assertThat(request.hasAgentFilter()).isFalse();

            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            // deterministycznie: AGENT_A (najmniejszy UUID w sort)
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
            assertThat(result.get().strategy()).isEqualTo("FIRST_AVAILABLE");
        }

        @Test
        @DisplayName("all_agents=FALSE + lista agentów – tylko przypisani agenci są kandydatami")
        void allAgentsFalseWithListFiltersCorrectly() {
            // Scan zwraca A, B, C – ale kolejka ma filter: tylko B i C
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B, AGENT_C));
            Set<UUID> eligible = new HashSet<>(Set.of(AGENT_B, AGENT_C));

            RoutingRequest request = buildRequestWithFilter("FIRST_AVAILABLE", List.of(), null, eligible);
            assertThat(request.hasAgentFilter()).isTrue();

            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            // Kandydatami są B i C; AGENT_B < AGENT_C w UUID string sort → wybieramy B
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
        }

        @Test
        @DisplayName("all_agents=FALSE + pusta lista – Optional.empty() i log WARNING")
        void allAgentsFalseEmptyListReturnsEmpty() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            Set<UUID> emptyEligible = new HashSet<>();

            RoutingRequest request = buildRequestWithFilter("FIRST_AVAILABLE", List.of(), null, emptyEligible);
            assertThat(request.hasAgentFilter()).isTrue();

            Optional<RoutingResult> result = find(request);

            // Silnik zwraca empty (brak przypisanych agentów)
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("sticky agent spoza eligibleAgentIds – pominięty, fallback na strategię")
        void stickyAgentOutsideEligibleSkippedFallbackToStrategy() {
            // AGENT_A jest sticky, ale nie należy do eligible; AGENT_B należy
            Set<UUID> eligible = new HashSet<>(Set.of(AGENT_B));
            stubScan(TENANT_ID, List.of(AGENT_B));

            RoutingRequest request = buildRequestWithFilter("FIRST_AVAILABLE", List.of(), AGENT_A, eligible);
            assertThat(request.hasAgentFilter()).isTrue();
            assertThat(request.eligibleAgentIds()).doesNotContain(AGENT_A);

            Optional<RoutingResult> result = find(request);

            // Sticky pominięty; fallback wybiera AGENT_B
            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();

            // Sesja Redis dla sticky agenta NIE powinna być odpytana
            verify(valueOps, never()).get(DefaultRoutingEngine.AGENT_SESSION_KEY_PREFIX + AGENT_A);
        }

        @Test
        @DisplayName("sticky agent z listy eligibleAgentIds – wybrany normalnie")
        void stickyAgentInsideEligibleSelectedNormally() {
            // AGENT_A jest sticky I należy do eligible → sticky flow normalnie
            Set<UUID> eligible = new HashSet<>(Set.of(AGENT_A, AGENT_B));
            stubStickySession(AGENT_A, TENANT_ID, "AVAILABLE");
            lenient().when(userService.findAgentByIdAndTenantId(AGENT_A, TENANT_ID))
                    .thenReturn(Optional.of(buildAgent(AGENT_A, List.of())));

            RoutingRequest request = buildRequestWithFilter("FIRST_AVAILABLE", List.of(), AGENT_A, eligible);

            Optional<RoutingResult> result = find(request);

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_A);
            assertThat(result.get().isSticky()).isTrue();
        }
    }

    // =========================================================================
    // Per-contact exclusions (BE-160 anti-ping-pong)
    // =========================================================================

    @Nested
    @DisplayName("Wykluczenia per kontakt po zwrocie do kolejki (BE-160)")
    class ReleaseExclusions {

        private RoutingRequest excluding(String strategy, UUID preferred, Set<UUID> excluded) {
            return new RoutingRequest(TENANT_ID, QUEUE_ID, strategy, List.of(), preferred, "EMAIL", null, excluded);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"FIRST_AVAILABLE", "ROUND_ROBIN", "SKILL_BASED"})
        @DisplayName("wykluczony agent jest pomijany przez kazda strategie, wybierany jest drugi")
        void skipsExcludedAgentInEveryStrategy(String strategy) {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
            lenient().when(userService.countActiveContactsByAgentIds(eq(TENANT_ID), anyList())).thenReturn(List.of());

            Optional<RoutingResult> result = find(excluding(strategy, null, Set.of(AGENT_A)));

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"FIRST_AVAILABLE", "ROUND_ROBIN", "SKILL_BASED"})
        @DisplayName("jedyny kandydat wykluczony -> brak agenta (kontakt zostaje QUEUED)")
        void onlyExcludedCandidateYieldsEmpty(String strategy) {
            stubScan(TENANT_ID, List.of(AGENT_A));

            assertThat(find(excluding(strategy, null, Set.of(AGENT_A)))).isEmpty();
        }

        @Test
        @DisplayName("sticky agent wykluczony -> sticky pominiety, fallback na strategie")
        void excludedStickyIsSkipped() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            Optional<RoutingResult> result =
                    find(excluding("FIRST_AVAILABLE", AGENT_A, Set.of(AGENT_A)));

            assertThat(result).isPresent();
            assertThat(result.get().agentId()).isEqualTo(AGENT_B);
            assertThat(result.get().isSticky()).isFalse();
        }

        @Test
        @DisplayName("wiele wykluczonych agentow naraz (release przez A, potem przez B)")
        void multipleExcludedAgents() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B, AGENT_C));

            Optional<RoutingResult> result =
                    find(excluding("FIRST_AVAILABLE", null, Set.of(AGENT_A, AGENT_B)));

            assertThat(result.get().agentId()).isEqualTo(AGENT_C);
        }

        @Test
        @DisplayName("brak wykluczen (siedmioargumentowy konstruktor) -> zachowanie bez zmian")
        void noExclusionsBehavesAsBefore() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));

            assertThat(find(buildRequest("FIRST_AVAILABLE", List.of(), null)).get().agentId())
                    .isEqualTo(AGENT_A);
        }
    }

    // =========================================================================
    // BE-358: agenci na kanale MOBILE
    // =========================================================================

    @Nested
    @DisplayName("Agenci MOBILE (BE-358)")
    class MobileAgents {

        private RoutingRequest requestFor(String channel, UUID preferred) {
            return new RoutingRequest(TENANT_ID, QUEUE_ID, "FIRST_AVAILABLE", List.of(), preferred, channel, null);
        }

        private void mobileStates(boolean liveA, boolean freshA) {
            when(mobileDevices.findMobileAgentStates(eq(TENANT_ID), any())).thenReturn(Map.of(
                    AGENT_A, new com.contactcenter.domain.mobiledevice.MobileAgentState(AGENT_A, liveA, freshA)));
        }

        @Test
        @DisplayName("glos: agent MOBILE bez zywego urzadzenia pominiety juz przy wyborze, kontakt idzie do agenta WEB")
        void voiceSkipsMobileAgentWithoutLiveDevice() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            mobileStates(false, false);

            assertThat(find(requestFor("VOICE", null)).orElseThrow().agentId()).isEqualTo(AGENT_B);
        }

        @Test
        @DisplayName("glos: agent MOBILE z zywym i swiezym urzadzeniem jest wybierany")
        void voiceKeepsReachableMobileAgent() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            mobileStates(true, true);

            assertThat(find(requestFor("VOICE", null)).orElseThrow().agentId()).isEqualTo(AGENT_A);
        }

        @Test
        @DisplayName("glos: jedyny agent MOBILE ma nieswieze urzadzenie (cisza ponad limit): brak kandydata")
        void voiceSkipsSilentDevice() {
            stubScan(TENANT_ID, List.of(AGENT_A));
            mobileStates(true, false);

            assertThat(find(requestFor("VOICE", null))).isEmpty();
        }

        @Test
        @DisplayName("EMAIL: agent MOBILE nie dostaje kontaktu nawet z zywym telefonem (decyzja wlasciciela 2026-12-28)")
        void emailNeverGoesToMobileAgent() {
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            mobileStates(true, true);

            assertThat(find(requestFor("EMAIL", null)).orElseThrow().agentId()).isEqualTo(AGENT_B);

            stubScan(TENANT_ID, List.of(AGENT_A));
            assertThat(find(requestFor("SOCIAL_FACEBOOK", null))).isEmpty();
        }

        @Test
        @DisplayName("sticky agent MOBILE bez zywego urzadzenia: sticky pominiety, fallback na strategie")
        void stickyMobileAgentWithoutDeviceIsSkipped() {
            stubStickySession(AGENT_A, TENANT_ID, "AVAILABLE");
            stubScan(TENANT_ID, List.of(AGENT_A, AGENT_B));
            mobileStates(false, false);

            RoutingResult r = find(requestFor("VOICE", AGENT_A)).orElseThrow();

            assertThat(r.agentId()).isEqualTo(AGENT_B);
            assertThat(r.isSticky()).isFalse();
        }

        @Test
        @DisplayName("blad odczytu stanu mobilnego: fail-open, routing dziala")
        void readFailureDoesNotStopRouting() {
            stubScan(TENANT_ID, List.of(AGENT_A));
            when(mobileDevices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("db"));

            assertThat(find(requestFor("VOICE", null))).isPresent();
        }
    }
}
