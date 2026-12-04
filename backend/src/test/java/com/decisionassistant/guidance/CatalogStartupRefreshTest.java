package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CatalogStartupRefreshTest {
    @Test void readyEventSchedulesOneImmediateRefreshOnTheSchedulerInsteadOfRunningInline() {
        var scheduler = mock(TaskScheduler.class);
        var worker = mock(CatalogRefreshWorker.class);
        var before = Instant.now();

        new CatalogStartupRefresh(scheduler, worker).afterStartup();

        var task = ArgumentCaptor.forClass(Runnable.class);
        var start = ArgumentCaptor.forClass(Instant.class);
        verify(scheduler, times(1)).schedule(task.capture(), start.capture());
        verifyNoMoreInteractions(scheduler);
        assertThat(start.getValue()).isBetween(before, Instant.now());
        verifyNoInteractions(worker);
        task.getValue().run();
        verify(worker, times(1)).refreshDue();
    }
}
