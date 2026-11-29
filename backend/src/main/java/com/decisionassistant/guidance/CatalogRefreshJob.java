package com.decisionassistant.guidance;

import com.decisionassistant.job.JobMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 운영 카탈로그 갱신 Cloud Run Job 일회 실행 경로(ADR 0026 결정 1). 기한이 된 가격 확인을 기존 worker로 처리한 뒤
 * 사양 확인 worker를 하나씩 실행하고 끝난다. 예약·48시간 간격·실패도 예약을 소비하는 규칙은 각 worker가 그대로 적용한다.
 * 개별 제품의 검증 실패는 정상 결과다. worker 밖으로 나온 예외(DB 오류 등)가 하나라도 있으면 나머지를 실행한 뒤 종료 코드 1을 남긴다.
 * 의도적으로 transaction을 열지 않는다. 각 worker가 외부 요청 전에 예약을 commit해야 재시도가 같은 요청을 반복하지 않는다.
 */
@Component
@ConditionalOnProperty(name = JobMode.PROPERTY, havingValue = JobMode.REFRESH_CATALOG)
class CatalogRefreshJob implements ApplicationRunner, ExitCodeGenerator {
    private static final Logger log = LoggerFactory.getLogger(CatalogRefreshJob.class);
    private final CatalogRefreshWorker prices;
    private final List<CatalogSpecificationRefresh> specifications;
    private final CatalogProperties config;
    private volatile int exitCode = 1;

    CatalogRefreshJob(CatalogRefreshWorker prices, List<CatalogSpecificationRefresh> specifications, CatalogProperties config) {
        this.prices = prices; this.specifications = List.copyOf(specifications); this.config = config;
    }

    @Override public void run(ApplicationArguments args) {
        boolean failed = false;
        String price;
        try {
            var summary = prices.refreshDueSummary();
            price = "price_outcome=success price_attempted=" + summary.attempted() + " price_verified=" + summary.verified()
                    + " price_failed=" + summary.failed();
        } catch (RuntimeException failure) {
            failed = true;
            // DB 오류 메시지에 행 값이 포함될 수 있으므로 예외 종류만 남긴다.
            price = "price_outcome=failed price_attempted=unknown price_verified=unknown price_failed=unknown price_error="
                    + failure.getClass().getName();
        }
        int specFailed = 0;
        for (var worker : specifications) {
            try {
                worker.refresh();
            } catch (RuntimeException failure) {
                specFailed++;
                log.error("catalog_spec_refresh_failed worker={} error={}", worker.getClass().getSimpleName(), failure.getClass().getName());
            }
        }
        if (specFailed > 0) failed = true;
        String monthly;
        try {
            monthly = String.valueOf(prices.monthlyCalls());
        } catch (RuntimeException failure) {
            failed = true;
            monthly = "unknown";
        }
        exitCode = failed ? 1 : 0;
        var line = "product_event=catalog_refresh_run outcome=" + (failed ? "failed " : "success ") + price
                + " spec_workers=" + specifications.size() + " spec_failed=" + specFailed
                + " monthly_calls=" + monthly + " monthly_limit=" + config.monthlyLimit();
        if (failed) log.error(line); else log.info(line);
    }

    @Override public int getExitCode() { return exitCode; }
}
