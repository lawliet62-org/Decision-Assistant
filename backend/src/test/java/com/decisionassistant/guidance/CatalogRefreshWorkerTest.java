package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.decisionassistant.guidance.DiscoveryContracts.OfficialOffer;
import static com.decisionassistant.guidance.DiscoveryContracts.OfficialProduct;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 가격 worker의 중단 스위치, 실행당 상한, 수집 경로 선택과 결과 기록을 DB 없이 확인한다. 실제 잠금·commit은 CatalogApiIntegrationTest가 본다. */
class CatalogRefreshWorkerTest {
    private static final String URL = "https://qcystore.co.kr/product/buds/1001/";
    private static final CatalogProperties ON = new CatalogProperties(true, true, "", 700);
    private static final WebProperties FIRECRAWL = new WebProperties(true, "", "key", Duration.ofSeconds(15));
    private static final WebProperties NO_FIRECRAWL = new WebProperties(false, "", "", Duration.ofSeconds(15));

    private final RecordingJdbc jdbc = new RecordingJdbc();
    private final CatalogProductRepository products = mock(CatalogProductRepository.class);
    private final FirecrawlWebEvidenceProvider web = mock(FirecrawlWebEvidenceProvider.class);
    private final QcyCatalogPriceSource direct = mock(QcyCatalogPriceSource.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);

    static Stream<Arguments> stopSwitches() {
        return Stream.of(
                Arguments.of("catalog off", new CatalogProperties(false, true, "", 700), FIRECRAWL, true),
                Arguments.of("refresh off", new CatalogProperties(true, false, "", 700), FIRECRAWL, true),
                Arguments.of("zero limit", new CatalogProperties(true, true, "", 0), FIRECRAWL, true),
                Arguments.of("negative limit", new CatalogProperties(true, true, "", -1), FIRECRAWL, true),
                Arguments.of("no collection path", ON, NO_FIRECRAWL, false));
    }

    @ParameterizedTest(name = "{0}") @MethodSource("stopSwitches")
    void stopSwitchSelectsReservesAndCallsNothing(String name, CatalogProperties config, WebProperties settings, boolean directEnabled) {
        var summary = worker(config, settings, directEnabled).refreshDueSummary();

        assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(0, 0));
        assertThat(jdbc.calls).isEmpty();
        verifyNoInteractions(products, web, direct, manager);
    }

    @Test void oneRunProcessesAtMostThirtyDueProducts() throws Exception {
        var stored = new HashMap<String, CatalogProduct>();
        when(products.claimNext(any())).thenAnswer(call -> {
            var product = product("p" + stored.size(), URL + stored.size(), 1);
            stored.put(product.id(), product);
            return Optional.of(product);
        });
        when(products.findById(anyString())).thenAnswer(call -> Optional.ofNullable(stored.get(call.<String>getArgument(0))));
        when(web.scrapeProduct(anyString())).thenThrow(new IllegalStateException("provider down"));

        var summary = worker(ON, FIRECRAWL, false).refreshDueSummary();

        assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(30, 0));
        verify(products, times(30)).claimNext(any());
        verify(web, times(30)).scrapeProduct(anyString());
        assertThat(jdbc.matching("catalog_monthly_usage")).hasSize(30)
                .allSatisfy(call -> assertThat(call.args()).containsExactly(YearMonth.now(ZoneOffset.UTC).toString(), 700));
    }

    @Test void exhaustedMonthlyReservationStopsTheRunBeforeAnyAttemptOrCall() throws Exception {
        var product = product("p1", URL, 1);
        when(products.claimNext(any())).thenReturn(Optional.of(product));
        jdbc.reserved = 0;

        var summary = worker(ON, FIRECRAWL, false).refreshDueSummary();

        assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(0, 0));
        verify(products, times(1)).claimNext(any());
        assertThat(jdbc.calls).extracting(Call::sql).allMatch(sql -> sql.contains("catalog_monthly_usage"));
        verify(products, never()).findById(anyString());
        verifyNoInteractions(web, direct);
    }

    static Stream<Arguments> collectionPaths() {
        return Stream.of(
                // Firecrawl과 직접 수집을 함께 켜면 CT06 고정 주소만 직접 수집한다.
                Arguments.of(FIRECRAWL, true, QcyCatalogPriceSource.URL, true),
                Arguments.of(FIRECRAWL, true, URL, false),
                Arguments.of(FIRECRAWL, false, QcyCatalogPriceSource.URL, false),
                Arguments.of(NO_FIRECRAWL, true, QcyCatalogPriceSource.URL, true));
    }

    @ParameterizedTest @MethodSource("collectionPaths")
    void collectionPathIsChosenPerProductAndDirectFailureIsNotRetriedThroughFirecrawl(
            WebProperties settings, boolean directEnabled, String url, boolean expectDirect) throws Exception {
        var product = product("p1", url, 1);
        if (settings.configured()) when(products.claimNext(any())).thenReturn(Optional.of(product), Optional.empty());
        else when(products.claimNextDirect(any(), eq(QcyCatalogPriceSource.URL))).thenReturn(Optional.of(product), Optional.empty());
        when(products.findById("p1")).thenReturn(Optional.of(product));
        when(direct.fetch(anyString())).thenThrow(new IllegalStateException("direct down"));
        when(web.scrapeProduct(anyString())).thenThrow(new IllegalStateException("firecrawl down"));

        var summary = worker(ON, settings, directEnabled).refreshDueSummary();

        assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
        if (expectDirect) {
            verify(direct, times(1)).fetch(url);
            verifyNoInteractions(web);
        } else {
            verify(web, times(1)).scrapeProduct(url);
            verifyNoInteractions(direct);
        }
        if (settings.configured()) verify(products, never()).claimNextDirect(any(), anyString());
        else verify(products, never()).claimNext(any());
        assertThat(outcome()).containsExactly("COLLECTION_FAILED", null, null);
    }

    @Test void collectionFailureKeepsTheVerifiedPriceAndLogsOnlyTheOutcome() throws Exception {
        var product = product("p1", URL, 1);
        var checkedAt = Instant.now().minus(Duration.ofHours(1));
        product.observed(offer(product, "20000", checkedAt));
        due(product, product);
        when(web.scrapeProduct(URL)).thenThrow(new IllegalStateException("private provider error token=secret"));

        try (var logs = new LogCapture(CatalogRefreshWorker.class)) {
            worker(ON, FIRECRAWL, false).refreshDueSummary();
            assertThat(logs.messages()).containsExactly("catalog_refresh product_id=p1 outcome=COLLECTION_FAILED");
        }
        assertThat(product.usableOffer().price()).isEqualByComparingTo("20000");
        assertThat(product.usableOffer().fetchedAt()).isEqualTo(checkedAt);
        assertThat(outcome()).containsExactly("COLLECTION_FAILED", null, null);
    }

    @Test void interruptedCollectionIsRecordedAsFailureAndRestoresTheInterruptFlag() throws Exception {
        var product = product("p1", QcyCatalogPriceSource.URL, 1);
        when(products.claimNextDirect(any(), eq(QcyCatalogPriceSource.URL))).thenReturn(Optional.of(product), Optional.empty());
        when(products.findById("p1")).thenReturn(Optional.of(product));
        when(direct.fetch(QcyCatalogPriceSource.URL)).thenThrow(new InterruptedException());
        try {
            var summary = worker(ON, NO_FIRECRAWL, true).refreshDueSummary();
            assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(outcome()).containsExactly("COLLECTION_FAILED", null, null);
    }

    @Test void lateResultForAnOlderRegistrationRevisionIsDiscarded() throws Exception {
        var claimed = product("p1", URL, 1);
        var current = product("p1", URL, 2);
        var checkedAt = Instant.now().minus(Duration.ofHours(1));
        current.observed(offer(current, "20000", checkedAt));
        due(claimed, current);
        when(web.scrapeProduct(URL)).thenReturn(page("Buds 1", 35000));

        var summary = worker(ON, FIRECRAWL, false).refreshDueSummary();

        assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
        assertThat(outcome()).containsExactly("REGISTRATION_CHANGED", null, null);
        assertThat(current.usableOffer().price()).isEqualByComparingTo("20000");
        assertThat(current.usableOffer().fetchedAt()).isEqualTo(checkedAt);
        assertThat(claimed.usableOffer()).isNull();
    }

    @ParameterizedTest(name = "previous {0} -> 35000 warns={1}")
    @CsvSource({"17500,true", "17501,false", "70000,true", "69999,false", ",false"})
    void largePriceChangeWarningUsesInclusiveDoubleAndHalfBoundaries(String previous, boolean warns) throws Exception {
        var product = product("p1", URL, 1);
        if (previous != null) product.observed(offer(product, previous, Instant.now().minus(Duration.ofHours(1))));
        due(product, product);
        when(web.scrapeProduct(URL)).thenReturn(page("Buds 1", 35000));

        try (var logs = new LogCapture(CatalogRefreshWorker.class)) {
            assertThat(worker(ON, FIRECRAWL, false).refreshDueSummary()).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 1));
            var expected = new ArrayList<String>();
            if (warns) expected.add("catalog_price_change product_id=p1 reason=PRICE_DOUBLED_OR_HALVED");
            expected.add("catalog_refresh product_id=p1 outcome=VERIFIED");
            assertThat(logs.messages()).containsExactlyElementsOf(expected);
        }
        assertThat(product.usableOffer().price()).isEqualByComparingTo("35000");
        assertThat(outcome()).containsExactly("VERIFIED", new BigDecimal("35000"), "KRW");
    }

    @Test void rejectedPreviousPriceIsNotUsedForTheChangeWarning() throws Exception {
        var product = product("p1", URL, 1);
        product.observed(offer(product, "10000", Instant.now().minus(Duration.ofHours(1))));
        product.rejected("PRICE_CONTEXT_MISSING");
        due(product, product);
        when(web.scrapeProduct(URL)).thenReturn(page("Buds 1", 35000));

        try (var logs = new LogCapture(CatalogRefreshWorker.class)) {
            worker(ON, FIRECRAWL, false).refreshDueSummary();
            assertThat(logs.messages()).containsExactly("catalog_refresh product_id=p1 outcome=VERIFIED");
        }
    }

    @Test void differentModelRemovesThePreviousOfferAndRecordsNoPrice() throws Exception {
        var product = product("p1", URL, 1);
        product.observed(offer(product, "20000", Instant.now().minus(Duration.ofHours(1))));
        due(product, product);
        when(web.scrapeProduct(URL)).thenReturn(page("Other model", 35000));

        var summary = worker(ON, FIRECRAWL, false).refreshDueSummary();

        assertThat(summary).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
        assertThat(product.usableOffer()).isNull();
        assertThat(outcome()).containsExactly("MODEL_MISMATCH", null, null);
    }

    private CatalogRefreshWorker worker(CatalogProperties config, WebProperties settings, boolean directEnabled) {
        return new CatalogRefreshWorker(config, settings, web, products, jdbc, manager, direct, directEnabled);
    }

    private void due(CatalogProduct claimed, CatalogProduct current) {
        when(products.claimNext(any())).thenReturn(Optional.of(claimed), Optional.empty());
        when(products.findById(claimed.id())).thenReturn(Optional.of(current));
    }

    /** 마지막 관측 갱신의 결과 코드, 가격, 통화. */
    private List<Object> outcome() {
        var updates = jdbc.matching("update catalog_observations");
        assertThat(updates).hasSize(1);
        var args = updates.getFirst().args();
        assertThat(args.getFirst()).isNotNull();
        return Arrays.asList(args.get(1), args.get(2), args.get(3));
    }

    private static CatalogProduct product(String id, String url, int revision) {
        var product = new CatalogProduct(id);
        product.register(revision, "Buds 1", url, "qcy-kr:buds 1", List.of(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        return product;
    }

    private static OfficialProduct offer(CatalogProduct product, String price, Instant checkedAt) {
        return new OfficialProduct(product.name(), product.expectedIdentity(), new OfficialOffer(product.purchaseUrl(), "QCY 공식몰",
                new BigDecimal(price), "KRW", null, checkedAt, "판매가", CatalogProperties.VERSION), "", "판매가 " + price + "원");
    }

    private static WebEvidenceProvider.Page page(String name, int price) {
        var data = "{\"@type\":\"Product\",\"name\":\"" + name + "\",\"sku\":\"" + name + "\",\"url\":\"" + URL
                + "\",\"offers\":{\"@type\":\"Offer\",\"priceCurrency\":\"KRW\",\"price\":" + price + "}}";
        var visible = String.format(java.util.Locale.ROOT, "%,d원", price);
        var html = "<script type='application/ld+json'>" + data + "</script><article itemscope itemtype='https://schema.org/Product'>"
                + "<h1 itemprop='name'>" + name + "</h1><table><tr><th>판매가</th><td>" + visible + "</td></tr></table></article>";
        return new WebEvidenceProvider.Page(name, "판매가 " + visible, html, URL);
    }

    record Call(String sql, List<Object> args) {}

    /** worker가 보내는 SQL과 인자를 기록하고 월 예약 결과만 바꿀 수 있는 JdbcTemplate. */
    static final class RecordingJdbc extends JdbcTemplate {
        final List<Call> calls = new ArrayList<>();
        int reserved = 1;

        @Override public int update(String sql, Object... args) {
            calls.add(new Call(sql, Arrays.asList(args)));
            return sql.contains("catalog_monthly_usage") ? reserved : 1;
        }

        List<Call> matching(String fragment) { return calls.stream().filter(call -> call.sql().contains(fragment)).toList(); }
    }

}
