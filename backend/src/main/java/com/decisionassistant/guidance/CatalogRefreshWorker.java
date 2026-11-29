package com.decisionassistant.guidance;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.*;
import java.util.UUID;

@Component
public class CatalogRefreshWorker {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CatalogRefreshWorker.class);
    private final CatalogProperties config;
    private final WebProperties web;
    private final FirecrawlWebEvidenceProvider provider;
    private final CatalogProductRepository products;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final QcyCatalogPriceSource direct;
    private final boolean directEnabled;
    public CatalogRefreshWorker(CatalogProperties config, WebProperties web, FirecrawlWebEvidenceProvider provider,
                                CatalogProductRepository products, JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this(config, web, provider, products, jdbc, manager, new QcyCatalogPriceSource(), false);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public CatalogRefreshWorker(CatalogProperties config, WebProperties web, FirecrawlWebEvidenceProvider provider,
                                CatalogProductRepository products, JdbcTemplate jdbc, PlatformTransactionManager manager,
                                QcyCatalogPriceSource direct,
                                @org.springframework.beans.factory.annotation.Value("${decision-assistant.catalog.qcy-direct-enabled:false}") boolean directEnabled) {
        this.config = config; this.web = web; this.provider = provider; this.products = products; this.jdbc = jdbc;
        this.direct = direct; this.directEnabled = directEnabled;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    record Work(String id, String url, String identity, int revision, UUID observation) {}
    /** 한 번의 처리에서 시도한 제품 수와 그중 검증에 성공한 수. 나머지는 검증 실패·수집 실패·등록 변경이다. */
    public record RunSummary(int attempted, int verified) {
        public int failed() { return attempted - verified; }
    }
    @Scheduled(fixedDelayString = "${decision-assistant.catalog.poll-interval:3600000}")
    public void refreshDue() { refreshDueSummary(); }
    /** {@link #refreshDue()}와 같은 처리이며 카탈로그 갱신 job이 실행 요약을 남기도록 결과 수를 돌려준다. */
    public RunSummary refreshDueSummary() {
        int attempted = 0, verified = 0;
        for (int i = 0; i < 30; i++) { // 기한이 된 제품만 순차 처리한다.
            var outcome = refreshOne();
            if (outcome == null) break;
            attempted++;
            if ("VERIFIED".equals(outcome)) verified++;
        }
        return new RunSummary(attempted, verified);
    }
    public void refreshNext() {
        refreshOne();
    }
    /** 이번 UTC 달에 예약된 시도 수. */
    public int monthlyCalls() {
        var calls = jdbc.queryForList("select calls from catalog_monthly_usage where month = ?", Integer.class,
                YearMonth.now(ZoneOffset.UTC).toString());
        return calls.isEmpty() ? 0 : calls.get(0);
    }
    /** 처리한 제품의 최종 결과 코드, 처리할 제품이 없거나 예약하지 못했으면 null. */
    private String refreshOne() {
        if (!config.enabled() || !config.refreshEnabled() || (!web.configured() && !directEnabled) || config.monthlyLimit() <= 0) return null;
        var now = Instant.now();
        var work = tx.execute(status -> {
            var product = (web.configured() ? products.claimNext(now)
                    : products.claimNextDirect(now, QcyCatalogPriceSource.URL)).orElse(null);
            if (product == null) return null;
            // 외부 요청 전에 quota와 당일 시도를 영속화한다. 재시작·동시 실행·실패도 한도를 공유한다.
            var reserved = jdbc.update("""
                    insert into catalog_monthly_usage(month, calls) values (?, 1)
                    on conflict (month) do update set calls = catalog_monthly_usage.calls + 1
                    where catalog_monthly_usage.calls < ?
                    """, YearMonth.now(ZoneOffset.UTC).toString(), Math.max(0, config.monthlyLimit()));
            if (reserved == 0) return null;
            product.attempted(now);
            var observation = UUID.randomUUID();
            jdbc.update("insert into catalog_observations(id,product_id,attempted_at,outcome) values (?,?,?,'ATTEMPTED')",
                    observation, product.id(), java.sql.Timestamp.from(now));
            return new Work(product.id(), product.purchaseUrl(), product.expectedIdentity(), product.revision(), observation);
        });
        if (work == null) return null;
        OfficialProductParser.Result inspected = null;
        String outcome;
        try {
            var page = directEnabled && QcyCatalogPriceSource.supports(work.url())
                    ? direct.fetch(work.url()) : provider.scrapeProduct(work.url());
            inspected = OfficialProductParser.inspect(work.url(), page, Instant.now(), true);
            outcome = inspected.product() == null ? inspected.rejection().name()
                    : work.identity().equals(inspected.product().identity()) ? "VERIFIED" : "MODEL_MISMATCH";
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            outcome = "COLLECTION_FAILED";
        }
        var result = inspected;
        var code = outcome;
        return tx.execute(status -> {
            var product = products.findById(work.id()).orElseThrow();
            var effective = product.revision() != work.revision() ? "REGISTRATION_CHANGED" : code;
            if ("VERIFIED".equals(effective)) {
                var previous = product.usableOffer();
                var price = result.product().offer().price();
                if (previous != null && (price.compareTo(previous.price().multiply(java.math.BigDecimal.valueOf(2))) >= 0
                        || price.multiply(java.math.BigDecimal.valueOf(2)).compareTo(previous.price()) <= 0))
                    log.warn("catalog_price_change product_id={} reason=PRICE_DOUBLED_OR_HALVED", work.id());
                product.observed(result.product());
            }
            else if (!"REGISTRATION_CHANGED".equals(effective)) product.rejected(effective);
            jdbc.update("update catalog_observations set completed_at=?,outcome=?,price=?,currency=? where id=?",
                    java.sql.Timestamp.from(Instant.now()), effective,
                    "VERIFIED".equals(effective) ? result.product().offer().price() : null,
                    "VERIFIED".equals(effective) ? "KRW" : null, work.observation());
            if ("VERIFIED".equals(effective)) log.info("catalog_refresh product_id={} outcome={}", work.id(), effective);
            else log.warn("catalog_refresh product_id={} outcome={}", work.id(), effective);
            return effective;
        });
    }
}
