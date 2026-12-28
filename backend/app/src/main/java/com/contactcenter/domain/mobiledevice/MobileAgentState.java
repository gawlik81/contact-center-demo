package com.contactcenter.domain.mobiledevice;

import java.util.UUID;

/**
 * BE-358: state of an agent whose voice channel is {@code MOBILE}, as seen by presence and routing.
 *
 * @param userId     the agent
 * @param liveDevice the agent has an active device with a live refresh family (liveness in the database, never a
 *                   Twilio registration, O1 of BE-352)
 * @param fresh      that device was seen within the tenant's {@code mobile_presence_max_silence_minutes}
 */
public record MobileAgentState(UUID userId, boolean liveDevice, boolean fresh) {

    /** The phone can be rung and the app counts as present: a live device seen within the tenant limit. */
    public boolean reachable() {
        return liveDevice && fresh;
    }
}
