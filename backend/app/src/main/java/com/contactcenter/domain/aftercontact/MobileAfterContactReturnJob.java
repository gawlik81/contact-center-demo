package com.contactcenter.domain.aftercontact;

import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls the delay queue and returns mobile agents from AFTER_CONTACT to AVAILABLE once their ACW time has elapsed
 * (EPIC-36, BE-359). Precision is one polling interval (default 5 s), which the owner accepted (about +-5 s).
 *
 * <p>Why a poller over a Redis delay queue and not a per-call timer: it survives a restart and a deploy (the schedule
 * is in Redis, not in a JVM timer), and it needs no extra infrastructure. Safe across instances twice over: ShedLock
 * lets one instance poll at a time, and even if two ever overlap the compare-and-set of
 * {@link MobileAfterContactService#returnDue} lets only one of them move the agent. Runs without a
 * {@code TenantContext}: the tenant of every entry is set explicitly (BE-350 / BE-358 pattern).
 */
@Slf4j
@Component
public class MobileAfterContactReturnJob {

    private final MobileAfterContactService service;
    private final int batchSize;

    public MobileAfterContactReturnJob(MobileAfterContactService service,
                                       @Value("${mobile.after-contact.batch-size:100}") int batchSize) {
        this.service = service;
        this.batchSize = batchSize;
    }

    @SchedulerLock(name = "MobileAfterContactReturnJob_returnDue",
            lockAtMostFor = "${shedlock.mobile-after-contact.at-most-for:PT30S}",
            lockAtLeastFor = "${shedlock.mobile-after-contact.at-least-for:PT4S}")
    @Scheduled(fixedDelayString = "${mobile.after-contact.poll-interval-ms:5000}",
            initialDelayString = "${mobile.after-contact.poll-interval-ms:5000}")
    public void returnDue() {
        try {
            int returned = service.returnDue(batchSize);
            if (returned > 0) {
                log.info("[AfterContact] Przywrócono agentów mobilnych na AVAILABLE po czasie ACW: {}", returned);
            }
        } catch (RuntimeException e) {
            log.error("[AfterContact] Przebieg powrotów po ACW nie powiódł się: {}", e.getMessage(), e);
        }
    }
}
