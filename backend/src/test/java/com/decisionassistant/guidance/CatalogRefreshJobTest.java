package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CatalogRefreshJobTest {
    private final CatalogRefreshWorker prices = mock(CatalogRefreshWorker.class);
    private final CatalogSpecificationRefresh first = mock(CatalogSpecificationRefresh.class);
    private final CatalogSpecificationRefresh second = mock(CatalogSpecificationRefresh.class);
    private final CatalogSpecificationRefresh third = mock(CatalogSpecificationRefresh.class);
    private final CatalogRefreshJob job = new CatalogRefreshJob(prices, List.of(first, second, third),
            new CatalogProperties(true, true, "classpath:catalog/earbuds.json", 500));

    @Test void refreshesPricesBeforeEverySpecificationAndSucceedsDespiteProductValidationFailures() {
        // 개별 제품의 검증 실패(verified < attempted)는 정상 결과라 종료 코드에 반영하지 않는다.
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(5, 3));
        when(prices.monthlyCalls()).thenReturn(42);
        job.run(null);
        var order = inOrder(prices, first, second, third);
        order.verify(prices).refreshDueSummary();
        order.verify(first).refresh();
        order.verify(second).refresh();
        order.verify(third).refresh();
        assertThat(job.getExitCode()).isZero();
    }

    @Test void successSummaryLineReportsCountsUsageAndLimit() {
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(5, 3));
        when(prices.monthlyCalls()).thenReturn(42);
        try (var logs = new LogCapture(CatalogRefreshJob.class)) {
            job.run(null);
            assertThat(logs.messages()).containsExactly("product_event=catalog_refresh_run outcome=success price_outcome=success "
                    + "price_attempted=5 price_verified=3 price_failed=2 spec_workers=3 spec_failed=0 monthly_calls=42 monthly_limit=500");
        }
    }

    @Test void priceFailureSummaryNamesOnlyTheExceptionType() {
        when(prices.refreshDueSummary()).thenThrow(new DataAccessResourceFailureException("db down row=secret"));
        when(prices.monthlyCalls()).thenReturn(7);
        try (var logs = new LogCapture(CatalogRefreshJob.class)) {
            job.run(null);
            assertThat(logs.messages()).containsExactly("product_event=catalog_refresh_run outcome=failed price_outcome=failed "
                    + "price_attempted=unknown price_verified=unknown price_failed=unknown "
                    + "price_error=org.springframework.dao.DataAccessResourceFailureException "
                    + "spec_workers=3 spec_failed=0 monthly_calls=7 monthly_limit=500");
        }
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    @Test void everySpecificationFailureIsCountedAndLoggedWithoutItsMessage() {
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(0, 0));
        doThrow(new DataAccessResourceFailureException("db down row=secret")).when(first).refresh();
        doThrow(new IllegalStateException("db down row=secret")).when(third).refresh();
        try (var logs = new LogCapture(CatalogRefreshJob.class)) {
            job.run(null);
            assertThat(logs.messages()).hasSize(3).noneMatch(message -> message.contains("secret"));
            assertThat(logs.messages().get(0)).startsWith("catalog_spec_refresh_failed worker=")
                    .endsWith(" error=org.springframework.dao.DataAccessResourceFailureException");
            assertThat(logs.messages().get(1)).endsWith(" error=java.lang.IllegalStateException");
            assertThat(logs.messages().get(2)).contains("outcome=failed price_outcome=success").contains(" spec_workers=3 spec_failed=2 ");
        }
        verify(second).refresh();
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    @Test void unreadableMonthlyUsageIsReportedAsUnknown() {
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(1, 1));
        when(prices.monthlyCalls()).thenThrow(new DataAccessResourceFailureException("db down"));
        try (var logs = new LogCapture(CatalogRefreshJob.class)) {
            job.run(null);
            assertThat(logs.messages()).containsExactly("product_event=catalog_refresh_run outcome=failed price_outcome=success "
                    + "price_attempted=1 price_verified=1 price_failed=0 spec_workers=3 spec_failed=0 monthly_calls=unknown monthly_limit=500");
        }
    }

    @Test void runWithoutSpecificationWorkersSucceeds() {
        var pricesOnly = new CatalogRefreshJob(prices, List.of(), new CatalogProperties(true, true, "classpath:catalog/earbuds.json", 500));
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(0, 0));
        pricesOnly.run(null);
        assertThat(pricesOnly.getExitCode()).isZero();
    }

    @Test void oneSpecificationFailureDoesNotSkipTheRestButFailsTheRun() {
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(0, 0));
        doThrow(new DataAccessResourceFailureException("db down")).when(second).refresh();
        job.run(null);
        verify(first).refresh();
        verify(third).refresh();
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    @Test void priceStageFailureStillRunsSpecificationsAndFailsTheRun() {
        when(prices.refreshDueSummary()).thenThrow(new DataAccessResourceFailureException("db down"));
        job.run(null);
        verify(first).refresh();
        verify(second).refresh();
        verify(third).refresh();
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    @Test void unreadableMonthlyUsageFailsTheRun() {
        when(prices.refreshDueSummary()).thenReturn(new CatalogRefreshWorker.RunSummary(1, 1));
        when(prices.monthlyCalls()).thenThrow(new DataAccessResourceFailureException("db down"));
        job.run(null);
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    @Test void doesNotReportSuccessBeforeRunning() {
        assertThat(job.getExitCode()).isEqualTo(1);
    }

    @Test void summaryCountsOnlyNonVerifiedOutcomesAsFailures() {
        var summary = new CatalogRefreshWorker.RunSummary(30, 21);
        assertThat(summary.failed()).isEqualTo(9);
    }
}
