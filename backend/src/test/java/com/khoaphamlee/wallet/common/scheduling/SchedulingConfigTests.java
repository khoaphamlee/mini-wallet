package com.khoaphamlee.wallet.common.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.khoaphamlee.wallet.payment.application.TopupExpiryJob;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.transaction.support.TransactionTemplate;

/** The other tests run without a scheduler, so only this class shows that the jobs really start. */
class SchedulingConfigTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class, TopupExpiryJob.class)
            .withBean(PaymentOrderRepository.class, () -> mock(PaymentOrderRepository.class))
            .withBean(TransactionService.class, () -> mock(TransactionService.class))
            .withBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void topupsExpireEveryMinuteByDefault() {
        contextRunner.run(context -> assertThat(
                        context.getBean(ScheduledTaskHolder.class).getScheduledTasks())
                .singleElement()
                .satisfies(task -> assertThat(((IntervalTask) task.getTask()).getIntervalDuration())
                        .isEqualTo(Duration.ofMinutes(1))));
    }

    @Test
    void jobsCanBeSwitchedOff() {
        contextRunner
                .withPropertyValues("app.jobs.enabled=false")
                .run(context -> assertThat(context)
                        .hasSingleBean(TopupExpiryJob.class)
                        .doesNotHaveBean(ScheduledTaskHolder.class));
    }
}
