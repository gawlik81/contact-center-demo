package com.contactcenter.infrastructure.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;

/**
 * Delay of scheduled jobs (BE-183): how long the most overdue task of each {@link ThreadPoolTaskScheduler} has been
 * waiting for a free thread. 0 while the pool keeps up; it grows when all threads are busy, which delays every
 * {@code @Scheduled} job and IVR timeout. Active/queued thread counts come from the built-in {@code executor.*}
 * meters.
 */
@Component
public class SchedulerLagMetrics implements MeterBinder {

    public static final String METRIC = "cc.scheduler.overdue";

    private final ObjectProvider<Map<String, ThreadPoolTaskScheduler>> schedulers;

    public SchedulerLagMetrics(ObjectProvider<Map<String, ThreadPoolTaskScheduler>> schedulers) {
        this.schedulers = schedulers;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Map<String, ThreadPoolTaskScheduler> beans = schedulers.getIfAvailable();
        if (beans != null) {
            beans.forEach((name, scheduler) -> bind(registry, name, scheduler));
        }
    }

    static void bind(MeterRegistry registry, String name, ThreadPoolTaskScheduler scheduler) {
        Gauge.builder(METRIC, scheduler, SchedulerLagMetrics::overdueSeconds)
                .description("How overdue the next task of the scheduler is")
                .baseUnit("seconds")
                .tag("name", name)
                .strongReference(true)
                .register(registry);
    }

    static double overdueSeconds(ThreadPoolTaskScheduler scheduler) {
        try {
            // the head of the delay queue is the task due soonest; a negative delay means it is late
            if (scheduler.getScheduledThreadPoolExecutor().getQueue().peek() instanceof Delayed head) {
                return Math.max(0, -head.getDelay(TimeUnit.MILLISECONDS)) / 1000.0;
            }
            return 0;
        } catch (IllegalStateException notInitialized) {
            return Double.NaN;
        }
    }
}
