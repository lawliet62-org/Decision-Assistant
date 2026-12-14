package com.decisionassistant.decision;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** ADR 0020 2026-11-28 추가: 만료 결정이 남지 않을 때까지 batch를 반복하고, 남거나 실패하면 종료 코드 1이다. */
@ExtendWith(OutputCaptureExtension.class)
class DecisionPurgeJobTest {
    private final DecisionPurgeWorker worker = mock(DecisionPurgeWorker.class);
    private final DecisionPurgeJob job = new DecisionPurgeJob(worker);

    @Test void repeatsBatchesUntilNothingIsLeftAndSucceeds(CapturedOutput output) {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(100, 100, 5, 0);
        when(worker.countExpired(any(Instant.class))).thenReturn(0L);
        job.run(null);
        verify(worker, times(4)).purgeBatch(any(Instant.class));
        assertThat(job.getExitCode()).isZero();
        assertThat(output).contains("product_event=decision_purge_run outcome=success purged=205 remaining=0");
    }

    @Test void stopsWithoutProgressAndReportsRemainingAsFailure(CapturedOutput output) {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(0);
        when(worker.countExpired(any(Instant.class))).thenReturn(3L);
        job.run(null);
        verify(worker, times(1)).purgeBatch(any(Instant.class));
        assertThat(job.getExitCode()).isEqualTo(1);
        assertThat(output).contains("outcome=incomplete purged=0 remaining=3");
    }

    @Test void stallingAfterPartialProgressStillFails(CapturedOutput output) {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(100, 0);
        when(worker.countExpired(any(Instant.class))).thenReturn(3L);
        job.run(null);
        verify(worker, times(2)).purgeBatch(any(Instant.class));
        assertThat(job.getExitCode()).isEqualTo(1);
        assertThat(output).contains("outcome=incomplete purged=100 remaining=3");
    }

    @Test void remainingCountUsesTheTimeOfTheLastBatch() {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(2, 0);
        when(worker.countExpired(any(Instant.class))).thenReturn(0L);
        job.run(null);
        var batches = ArgumentCaptor.forClass(Instant.class);
        var counted = ArgumentCaptor.forClass(Instant.class);
        verify(worker, times(2)).purgeBatch(batches.capture());
        verify(worker).countExpired(counted.capture());
        assertThat(counted.getValue()).isSameAs(batches.getAllValues().getLast());
        assertThat(batches.getAllValues().getLast()).isAfterOrEqualTo(batches.getAllValues().getFirst());
    }

    @Test void failureYieldsNonZeroExitCode(CapturedOutput output) {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(100).thenThrow(new DataAccessResourceFailureException("db down"));
        job.run(null);
        verify(worker, never()).countExpired(any(Instant.class));
        assertThat(job.getExitCode()).isEqualTo(1);
        // 초기값 1과 구분하도록 실패 경로가 남기는 log를 함께 단언한다.
        assertThat(output).contains("outcome=failed purged=100 remaining=unknown");
    }

    @Test void failureAfterASuccessfulRunResetsExitCode() {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(0);
        when(worker.countExpired(any(Instant.class))).thenReturn(0L).thenThrow(new DataAccessResourceFailureException("db down"));
        job.run(null);
        assertThat(job.getExitCode()).isZero();

        job.run(null);
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    /** DB 오류 메시지에는 행 값이 포함될 수 있으므로 예외 종류만 log에 남긴다. */
    @Test void failureLogNamesTheExceptionTypeButNotItsMessage(CapturedOutput output) {
        when(worker.purgeBatch(any(Instant.class))).thenReturn(0);
        when(worker.countExpired(any(Instant.class)))
                .thenThrow(new DataAccessResourceFailureException("row-value-fixture owner@example.com"));
        job.run(null);
        assertThat(job.getExitCode()).isEqualTo(1);
        assertThat(output).contains("outcome=failed purged=0 remaining=unknown error="
                + DataAccessResourceFailureException.class.getName());
        assertThat(output).doesNotContain("row-value-fixture").doesNotContain("owner@example.com");
    }

    @Test void doesNotReportSuccessBeforeRunning() {
        assertThat(job.getExitCode()).isEqualTo(1);
    }
}
