package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-EVD-01: 수집은 최대 2회 시도하고, 수동 재시도는 시도 횟수를 초기화한다. */
class EvidenceImportTest {
    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant T1 = T0.plusSeconds(10);
    private static final Instant T2 = T0.plusSeconds(20);

    private final UUID decisionId = UUID.randomUUID();
    private final UUID optionId = UUID.randomUUID();

    @Test
    void startsPendingWithoutAttemptsOrResult() {
        var run = new EvidenceImport(decisionId, optionId, "https://example.com/a", T0);
        assertThat(run.id()).isNotNull();
        assertThat(run.decisionId()).isEqualTo(decisionId);
        assertThat(run.optionId()).isEqualTo(optionId);
        assertThat(run.url()).isEqualTo("https://example.com/a");
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(run.attemptCount()).isZero();
        assertThat(run.createdAt()).isEqualTo(T0);
        assertThat(run.title()).isNull();
        assertThat(run.contentHash()).isNull();
        assertThat(run.excerpt()).isNull();
        assertThat(run.provider()).isNull();
        assertThat(run.error()).isNull();
        assertThat(run.fetchedAt()).isNull();
    }

    @Test
    void firstFailureReturnsToPendingAndSecondFailureIsFinal() {
        var run = new EvidenceImport(decisionId, optionId, "https://example.com/a", T0);
        run.running(T1);
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.RUNNING);
        assertThat(run.attemptCount()).isEqualTo(1);
        run.failed("first", "firecrawl", T1);
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(run.error()).isEqualTo("first");
        assertThat(run.provider()).isEqualTo("firecrawl");
        run.running(T2);
        run.failed("second", "firecrawl", T2);
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.FAILED);
        assertThat(run.attemptCount()).isEqualTo(2);
        assertThat(run.error()).isEqualTo("second");
        assertThat(run.fetchedAt()).isNull();
    }

    @Test
    void manualRetryResetsAttemptsAndClearsTheErrorSoTwoMoreAttemptsAreAllowed() {
        var run = new EvidenceImport(decisionId, optionId, "https://example.com/a", T0);
        run.running(T1); run.failed("e", "firecrawl", T1);
        run.running(T1); run.failed("e", "firecrawl", T1);
        run.retry(T2);
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(run.attemptCount()).isZero();
        assertThat(run.error()).isNull();
        run.running(T2); run.failed("again", "firecrawl", T2);
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.PENDING);
    }

    @Test
    void successAfterAFailedAttemptClearsTheErrorAndRecordsFetchTime() {
        var run = new EvidenceImport(decisionId, optionId, "https://example.com/a", T0);
        run.running(T1); run.failed("e", "firecrawl", T1);
        run.running(T2);
        run.succeeded("Title", "hash", "excerpt", "firecrawl", T2);
        assertThat(run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(run.error()).isNull();
        assertThat(run.title()).isEqualTo("Title");
        assertThat(run.contentHash()).isEqualTo("hash");
        assertThat(run.excerpt()).isEqualTo("excerpt");
        assertThat(run.provider()).isEqualTo("firecrawl");
        assertThat(run.fetchedAt()).isEqualTo(T2);
        assertThat(run.attemptCount()).isEqualTo(2);
    }
}
