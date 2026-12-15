package com.decisionassistant.guidance;

import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionTypes;
import com.decisionassistant.template.IntakeTemplates;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogDiscoveryTest {
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    private static OfficialOffer offer(Instant fetchedAt) {
        return new OfficialOffer("https://qcystore.co.kr/product/a/1/", "QCY 공식몰", BigDecimal.ONE, "KRW", null, fetchedAt, "판매가", CatalogProperties.VERSION);
    }

    @Test void priceIsFreshForLessThanSeventyTwoHoursAndNeverFromTheFuture() {
        assertThat(CatalogDiscovery.fresh(offer(NOW), NOW)).isTrue();
        assertThat(CatalogDiscovery.fresh(offer(NOW.minus(Duration.ofHours(72)).plusNanos(1)), NOW)).isTrue();
        assertThat(CatalogDiscovery.fresh(offer(NOW.minus(Duration.ofHours(72))), NOW)).isFalse();
        assertThat(CatalogDiscovery.fresh(offer(NOW.plusSeconds(1)), NOW)).isFalse();
        assertThat(CatalogDiscovery.fresh(offer(null), NOW)).isFalse();
        assertThat(CatalogDiscovery.fresh(null, NOW)).isFalse();
        assertThat(CatalogDiscovery.priceStatus(null)).isEqualTo("UNVERIFIED");
        assertThat(CatalogDiscovery.priceStatus(offer(Instant.now()))).isEqualTo("VERIFIED");
        assertThat(CatalogDiscovery.priceStatus(offer(Instant.now().minus(Duration.ofHours(73))))).isEqualTo("EXPIRED");
    }

    private final CatalogProductRepository products = mock(CatalogProductRepository.class);
    private final CandidateSuggestionRepository candidates = mock(CandidateSuggestionRepository.class);
    private final CatalogDiscovery discovery = new CatalogDiscovery(products, candidates, new IntakeTemplates(), new SimpleMeterRegistry());
    private final Decision decision = new Decision(UUID.randomUUID(), "비교", DecisionTypes.TemplateKey.EARBUDS, "earbuds-v1", Instant.now());
    private final ProductDiscovery run = new ProductDiscovery(decision.id(), new DiscoveryRequest(CatalogProperties.TEMPLATE, null, List.of(),
            new BigDecimal("100000"), null, false, false, false, false, Map.of()));

    private static String url(String id) { return "https://qcystore.co.kr/product/" + id + "/" + Math.abs(id.hashCode() % 1000) + "/"; }
    private static CatalogProduct product(String id, String name, String price) {
        var product = new CatalogProduct(id);
        product.register(1, name, url(id), "qcy:" + id, List.of(), true, "QCY", CatalogProduct.BrandStatus.KNOWN);
        if (price != null) product.observed(new OfficialProduct(name, "qcy:" + id, new OfficialOffer(url(id), "QCY 공식몰", new BigDecimal(price), "KRW",
                null, Instant.now(), "판매가", OfficialStorePolicy.VERSION), "", "판매가 " + price + "원"));
        return product;
    }

    @Test void excludesHistoryAndOptionsThenFillsFiveSlotsByGroupBeforePrice() {
        var previousIdentity = new CandidateSuggestion(decision.id(), "예전 이름", "https://qcystore.co.kr/product/other/9/", "", CatalogProperties.VERSION, Instant.now());
        previousIdentity.catalogSnapshot("catalog:g", null);
        var previousUrl = new CandidateSuggestion(decision.id(), "다른 이름", url("h"), "", CatalogProperties.VERSION, Instant.now());
        when(candidates.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of(previousIdentity, previousUrl));
        decision.addOption(null, "Buds-F", null, null, null);
        // 예산 100000원: J(100000)는 경계상 이내, B는 초과, D는 가격이 없어 UNKNOWN이다. F·G·H는 이력·옵션으로 제외된다.
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(
                product("a", "Buds A", "50000"), product("b", "Buds B", "100001"), product("d", "Buds D", null),
                product("e", "Buds E", "30000"), product("f", "Buds F", "1000"), product("g", "Buds G", "1000"),
                product("h", "Buds H", "1000"), product("i", "Buds I", "95000"), product("j", "Buds J", "100000"),
                product("k", "Buds K", "99000")));
        discovery.populate(decision, run);
        @SuppressWarnings("unchecked") ArgumentCaptor<List<CandidateSuggestion>> saved = ArgumentCaptor.forClass(List.class);
        verify(candidates).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(CandidateSuggestion::name).containsExactly("Buds E", "Buds A", "Buds I", "Buds K", "Buds J");
        assertThat(saved.getValue()).allSatisfy(item -> {
            assertThat(item.generation()).isEqualTo(run.generation());
            assertThat(item.catalog()).isTrue();
            assertThat(item.productIdentity()).startsWith("catalog:");
            assertThat(item.facts().getFirst().name()).isEqualTo("가격");
            assertThat(item.reason()).contains("선택한 예산 이내");
        });
        assertThat(run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);
        assertThat(run.policyVersion()).isEqualTo(CatalogProperties.VERSION);
        assertThat(run.displayedGeneration()).isEqualTo(run.generation());
        assertThat(run.emptyReason()).isNull();
    }

    @Test void missingPriceIsUnknownAndRankedBeforeOverBudgetWithoutPriceFact() {
        when(candidates.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of());
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(product("b", "Buds B", "100001"), product("d", "Buds D", null)));
        discovery.populate(decision, run);
        @SuppressWarnings("unchecked") ArgumentCaptor<List<CandidateSuggestion>> saved = ArgumentCaptor.forClass(List.class);
        verify(candidates).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(CandidateSuggestion::name).containsExactly("Buds D", "Buds B");
        assertThat(saved.getValue().getFirst().officialOffer()).isNull();
        assertThat(saved.getValue().getFirst().facts()).isEmpty();
        assertThat(saved.getValue().getFirst().reason()).contains("72시간 안에 확인한 판매가가 없어");
        assertThat(saved.getValue().getLast().reason()).contains("선택한 예산을 초과합니다");
    }

    @Test void emptyCatalogAndFullyExcludedCatalogAreDistinctEmptyResults() {
        when(candidates.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of());
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(List.of());
        discovery.populate(decision, run);
        assertThat(run.emptyReason()).isEqualTo("CATALOG_EMPTY");
        assertThat(run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);

        var refreshed = new ProductDiscovery(decision.id(), run.conditions());
        refreshed.running(); refreshed.finish(ProductDiscovery.Status.SUCCEEDED, null); refreshed.displayCurrentGeneration(); refreshed.refresh();
        var previous = new CandidateSuggestion(decision.id(), "Buds A", url("a"), "", CatalogProperties.VERSION, Instant.now());
        previous.catalogSnapshot("catalog:a", null);
        when(candidates.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of(previous));
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(product("a", "Buds A", "50000")));
        discovery.populate(decision, refreshed);
        assertThat(refreshed.emptyReason()).isEqualTo("NO_NEW_PRODUCTS");
        assertThat(refreshed.displayedGeneration()).isZero();
        verify(candidates, times(2)).saveAll(List.of());
    }
}
