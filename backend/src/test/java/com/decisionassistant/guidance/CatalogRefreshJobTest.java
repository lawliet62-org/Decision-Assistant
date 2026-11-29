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
