package com.decisionassistant.decision;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * BR-DELETE-01·ADR 0020: 삭제 시각부터 30일이 지난 결정을 최대 100개씩 고르고 결정별로 잠금·재확인해 삭제한다.
 * SQL 자체의 동작은 DecisionPurgeJobIntegrationTest가 PostgreSQL에서 검증한다.
 */
class DecisionPurgeWorkerTest {
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final Timestamp CUTOFF = Timestamp.from(Instant.parse("2026-11-01T12:00:00Z"));
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DecisionRetentionService service = mock(DecisionRetentionService.class);
    private final DecisionPurgeWorker worker = new DecisionPurgeWorker(jdbc, service);

    @Test
    void countsOnlyDecisionsThatWereActuallyPurgedWithTheSameTime() {
        var first = UUID.randomUUID();
        var restored = UUID.randomUUID();
        var third = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), eq(UUID.class), any(Object[].class))).thenReturn(List.of(first, restored, third));
        when(service.purgeExpired(first, NOW)).thenReturn(true);
        when(service.purgeExpired(restored, NOW)).thenReturn(false);
        when(service.purgeExpired(third, NOW)).thenReturn(true);

        assertThat(worker.purgeBatch(NOW)).isEqualTo(2);

        var order = inOrder(service);
        order.verify(service).purgeExpired(first, NOW);
        order.verify(service).purgeExpired(restored, NOW);
        order.verify(service).purgeExpired(third, NOW);
    }

    @Test
    void selectsAtMostOneHundredOldestDecisionsDeletedThirtyDaysAgo() {
        when(jdbc.queryForList(anyString(), eq(UUID.class), any(Object[].class))).thenReturn(List.of());

        assertThat(worker.purgeBatch(NOW)).isZero();

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(UUID.class), eq(CUTOFF));
        assertThat(DecisionPurgeWorker.BATCH_SIZE).isEqualTo(100);
        assertThat(sql.getValue()).contains("deleted_at <= ?").contains("order by deleted_at, id").endsWith("limit 100");
        verifyNoInteractions(service);
    }

    @Test
    void remainingCountUsesTheSameThirtyDayCutoff() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(4L);

        assertThat(worker.countExpired(NOW)).isEqualTo(4L);

        verify(jdbc).queryForObject(contains("deleted_at <= ?"), eq(Long.class), eq(CUTOFF));
    }

    @Test
    void scheduledPurgeRunsOneBatchAtTheCurrentTime() {
        when(jdbc.queryForList(anyString(), eq(UUID.class), any(Object[].class))).thenReturn(List.of());
        var before = Instant.now();

        worker.purge();

        var cutoff = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).queryForList(anyString(), eq(UUID.class), cutoff.capture());
        var used = ((Timestamp) cutoff.getValue()).toInstant().plus(java.time.Duration.ofDays(30));
        assertThat(used).isBetween(before, Instant.now());
    }
}
