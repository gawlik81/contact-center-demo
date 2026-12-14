package com.contactcenter.domain.campaign;

import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** BE-232: Spring picks the @Autowired constructor (two constructors exist) and resolves the lookup settings. */
@DisplayName("OrphanedDialingReaper: wybor konstruktora i ustawienia lookupu przez Spring")
class OrphanedDialingReaperWiringTest {

    @Test
    @DisplayName("kontekst Springa uzywa konstruktora z adapterem i czyta max-per-pass / budget-seconds")
    void springUsesTheAutowiredConstructor() {
        TelephonyAdapter adapter = mock(TelephonyAdapter.class);
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().getSystemProperties().put("dialer.dialing-reaper.twilio-lookup.max-per-pass", "7");
            ctx.getEnvironment().getSystemProperties().put("dialer.dialing-reaper.twilio-lookup.budget-seconds", "11");
            ctx.registerBean(TenantService.class, () -> mock(TenantService.class));
            ctx.registerBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));
            ctx.registerBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
            ctx.registerBean(LockSkipMetrics.class, () -> new LockSkipMetrics(new SimpleMeterRegistry()));
            ctx.registerBean(TelephonyAdapter.class, () -> adapter);
            ctx.registerBean(OrphanedDialingReaper.class);
            ctx.refresh();

            OrphanedDialingReaper reaper = ctx.getBean(OrphanedDialingReaper.class);
            assertThat(ReflectionTestUtils.getField(reaper, "telephonyAdapter")).isSameAs(adapter);
            assertThat(ReflectionTestUtils.getField(reaper, "lookupMaxPerPass")).isEqualTo(7);
            assertThat(ReflectionTestUtils.getField(reaper, "lookupBudget")).isEqualTo(Duration.ofSeconds(11));
        }
    }

    @Test
    @DisplayName("bez beana TelephonyAdapter reaper startuje (lookup wylaczony)")
    void startsWithoutATelephonyAdapter() {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.registerBean(TenantService.class, () -> mock(TenantService.class));
            ctx.registerBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));
            ctx.registerBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
            ctx.registerBean(LockSkipMetrics.class, () -> new LockSkipMetrics(new SimpleMeterRegistry()));
            ctx.registerBean(OrphanedDialingReaper.class);
            ctx.refresh();

            assertThat(ReflectionTestUtils.getField(ctx.getBean(OrphanedDialingReaper.class), "telephonyAdapter"))
                    .isNull();
        }
    }
}
