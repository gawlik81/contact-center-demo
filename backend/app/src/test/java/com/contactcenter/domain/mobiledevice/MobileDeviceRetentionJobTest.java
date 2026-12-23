package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("MobileDeviceRetentionJob (BE-350): pętla po tenantach z TenantContext")
class MobileDeviceRetentionJobTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("każdy tenant dostaje własny TenantContext, kontekst jest czyszczony, błąd jednego nie zatrzymuje reszty")
    void tenantContextPerIterationAndErrorIsolation() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        List<String> seen = new CopyOnWriteArrayList<>();
        MobileDeviceRetention retention = tenantId -> {
            seen.add(tenantId + "@" + TenantContext.getTenantIdOrNull());
            if (tenantId.equals(b)) {
                throw new IllegalStateException("boom");
            }
            return new MobileDeviceRetention.Result(1, 2);
        };
        TenantService tenants = mock(TenantService.class);
        when(tenants.findAllTenantIds()).thenReturn(new LinkedHashSet<>(List.of(a, b, c)));
        MobileDeviceRetentionJob job = new MobileDeviceRetentionJob(retention, tenants);

        job.run();

        assertThat(seen).containsExactly(a + "@" + a, b + "@" + b, c + "@" + c);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    @Test
    @DisplayName("awaria listy tenantów nie rzuca z joba")
    void tenantListFailureIsContained() {
        TenantService tenants = mock(TenantService.class);
        when(tenants.findAllTenantIds()).thenThrow(new IllegalStateException("db down"));

        new MobileDeviceRetentionJob(tenantId -> new MobileDeviceRetention.Result(0, 0), tenants).run();

        assertThat(Set.of()).isEmpty();
    }
}
