package com.khoaphamlee.wallet.common.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.khoaphamlee.wallet.audit.application.AuditLogCleanupJob;
import com.khoaphamlee.wallet.audit.infra.AuditLogRepository;
import com.khoaphamlee.wallet.outbox.application.OutboxRelay;
import com.khoaphamlee.wallet.outbox.infra.OutboxEventRepository;
import com.khoaphamlee.wallet.payment.application.TopupExpiryJob;
import com.khoaphamlee.wallet.payment.application.TopupMetrics;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import com.khoaphamlee.wallet.reconciliation.application.ReconciliationJob;
import com.khoaphamlee.wallet.reconciliation.infra.ReconciliationRepository;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.config.Task;
import org.springframework.scheduling.support.SimpleTriggerContext;
import org.springframework.transaction.support.TransactionTemplate;

/** The other tests run without a scheduler, so only this class shows that the jobs really start. */
class SchedulingConfigTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class, TopupMetrics.class)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(PaymentOrderRepository.class, () -> mock(PaymentOrderRepository.class))
            .withBean(TransactionService.class, () -> mock(TransactionService.class))
            .withBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class))
            .withBean(ReconciliationRepository.class, () -> mock(ReconciliationRepository.class))
            .withBean(AuditLogRepository.class, () -> mock(AuditLogRepository.class))
            .withBean(OutboxEventRepository.class, () -> mock(OutboxEventRepository.class))
            .withBean(RabbitTemplate.class, () -> mock(RabbitTemplate.class))
            .withBean(TopicExchange.class, () -> new TopicExchange("test"))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void topupsExpireEveryMinute() {
        assertSchedule(
                TopupExpiryJob.class,
                task -> assertThat(((IntervalTask) task).getIntervalDuration()).isEqualTo(Duration.ofMinutes(1)));
    }

    @Test
    void eventsArePublishedEveryTwoSeconds() {
        assertSchedule(
                OutboxRelay.class,
                task -> assertThat(((IntervalTask) task).getIntervalDuration()).isEqualTo(Duration.ofSeconds(2)));
    }

    /** 02:00 in Vietnam is 19:00 UTC on the day before. */
    @Test
    void reconciliationRunsAtTwoInTheMorningInVietnam() {
        Clock noon = Clock.fixed(Instant.parse("2027-01-10T12:00:00Z"), ZoneOffset.UTC);

        assertSchedule(
                ReconciliationJob.class,
                task -> assertThat(((CronTask) task).getTrigger().nextExecution(new SimpleTriggerContext(noon)))
                        .isEqualTo("2027-01-10T19:00:00Z"));
    }

    @Test
    void expiredAuditLogsAreDeletedAtThreeInTheMorningInVietnam() {
        Clock noon = Clock.fixed(Instant.parse("2027-01-10T12:00:00Z"), ZoneOffset.UTC);

        assertSchedule(
                AuditLogCleanupJob.class,
                task -> assertThat(((CronTask) task).getTrigger().nextExecution(new SimpleTriggerContext(noon)))
                        .isEqualTo("2027-01-10T20:00:00Z"));
    }

    @Test
    void jobsCanBeSwitchedOff() {
        contextRunner
                .withUserConfiguration(TopupExpiryJob.class)
                .withPropertyValues("app.jobs.enabled=false")
                .run(context -> assertThat(context)
                        .hasSingleBean(TopupExpiryJob.class)
                        .doesNotHaveBean(ScheduledTaskHolder.class));
    }

    private void assertSchedule(Class<?> job, Consumer<Task> schedule) {
        contextRunner
                .withUserConfiguration(job)
                .run(context -> assertThat(
                                context.getBean(ScheduledTaskHolder.class).getScheduledTasks())
                        .singleElement()
                        .satisfies(task -> schedule.accept(task.getTask())));
    }
}
