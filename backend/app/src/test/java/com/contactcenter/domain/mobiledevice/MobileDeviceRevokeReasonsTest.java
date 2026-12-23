package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.SessionCloseReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-350: every value written to {@code revoke_reason VARCHAR(32)} fits the column. */
@DisplayName("MobileDeviceRevokeReasons: długość revoke_reason <= 32")
class MobileDeviceRevokeReasonsTest {

    @Test
    @DisplayName("każda nazwa SessionCloseReason mieści się w VARCHAR(32)")
    void everySessionCloseReasonFits() {
        for (SessionCloseReason reason : SessionCloseReason.values()) {
            assertThat(MobileDeviceRevokeReasons.of(reason).length())
                    .as(reason.name()).isBetween(1, MobileDeviceRevokeReasons.MAX_LENGTH);
        }
    }

    @Test
    @DisplayName("własne powody urządzenia mieszczą się w VARCHAR(32)")
    void ownReasonsFit() {
        assertThat(MobileDeviceRevokeReasons.REPLACED.length()).isLessThanOrEqualTo(32);
        assertThat(MobileDeviceRevokeReasons.UNREGISTERED.length()).isLessThanOrEqualTo(32);
        assertThat(MobileDeviceRevokeReasons.SESSION_ENDED.length()).isLessThanOrEqualTo(32);
        assertThat(MobileDeviceRevokeReasons.MOBILE_APP_DISABLED.length())
                .isLessThanOrEqualTo(MobileDeviceRevokeReasons.MAX_LENGTH);
    }
}
