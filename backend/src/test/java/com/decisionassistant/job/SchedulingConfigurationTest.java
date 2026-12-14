package com.decisionassistant.job;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;

/** web service는 예약 작업을 등록하고, job mode에서는 어떤 {@code @Scheduled} 작업도 등록하지 않는다. */
class SchedulingConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfiguration.class);

    @Test
    void webServiceEnablesScheduling() {
        runner.run(context -> assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
        runner.withPropertyValues(JobMode.PROPERTY + "= ")
                .run(context -> assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void jobModeDoesNotEnableScheduling() {
        for (var job : new String[]{JobMode.PURGE_EXPIRED_DECISIONS, JobMode.REFRESH_CATALOG}) {
            runner.withPropertyValues(JobMode.PROPERTY + "=" + job).run(context -> {
                assertThat(context).doesNotHaveBean(SchedulingConfiguration.class);
                assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class);
            });
        }
    }
}
