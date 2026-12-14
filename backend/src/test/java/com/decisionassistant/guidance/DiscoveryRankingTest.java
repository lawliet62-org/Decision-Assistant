package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static com.decisionassistant.guidance.DiscoveryRanking.Group.*;
import static org.assertj.core.api.Assertions.*;

class DiscoveryRankingTest {
    private static final BigDecimal BUDGET = new BigDecimal("200000");

    private static OfficialOffer offer(String price, String policy, Instant fetchedAt) {
        return new OfficialOffer("https://qcystore.co.kr/product/a/1/", "QCY 공식몰", new BigDecimal(price), "KRW", null,
                fetchedAt, "판매가", policy);
    }
    private static OfficialOffer official(String price) { return offer(price, OfficialStorePolicy.VERSION, Instant.now()); }
    private static RequirementCheck check(String id, RequirementStatus status) {
        return new RequirementCheck(id, id, "지원 필수", status, List.of(), status == RequirementStatus.UNKNOWN ? UnknownReason.MISSING : null);
    }

    @Test void missingOfficialOfferIsLegacyEvenWhenACheckIsBelow() {
        assertThat(DiscoveryRanking.group(null, List.of(), BUDGET)).isEqualTo(LEGACY);
        assertThat(DiscoveryRanking.group(null, List.of(check("anc", RequirementStatus.BELOW)), BUDGET, null)).isEqualTo(LEGACY);
    }

    @Test void belowTakesPrecedenceOverUnknownAndBudgetIsInclusive() {
        assertThat(DiscoveryRanking.group(official("100000"), List.of(check("anc", RequirementStatus.UNKNOWN), check("memory", RequirementStatus.BELOW)), BUDGET))
                .isEqualTo(BELOW);
        assertThat(DiscoveryRanking.group(official("200000"), List.of(), BUDGET)).isEqualTo(RECOMMENDED);
        assertThat(DiscoveryRanking.group(official("200001"), List.of(), BUDGET)).isEqualTo(BELOW);
        assertThat(DiscoveryRanking.group(official("200001"), List.of(check("anc", RequirementStatus.UNKNOWN)), BUDGET)).isEqualTo(BELOW);
        assertThat(DiscoveryRanking.group(official("999999999"), List.of(), null)).isEqualTo(RECOMMENDED);
        assertThat(DiscoveryRanking.group(official("100000"), List.of(check("anc", RequirementStatus.UNKNOWN)), BUDGET)).isEqualTo(UNKNOWN);
        assertThat(DiscoveryRanking.group(official("100000"), List.of(check("anc", RequirementStatus.MEETS)), BUDGET)).isEqualTo(RECOMMENDED);
    }

    @Test void compatibilityCheckJoinsMinimumChecksWithoutReplacingThem() {
        var meets = List.of(check("anc", RequirementStatus.MEETS));
        assertThat(DiscoveryRanking.group(official("100000"), meets, BUDGET, check("compatibility", RequirementStatus.BELOW))).isEqualTo(BELOW);
        assertThat(DiscoveryRanking.group(official("100000"), meets, BUDGET, check("compatibility", RequirementStatus.UNKNOWN))).isEqualTo(UNKNOWN);
        assertThat(DiscoveryRanking.group(official("100000"), meets, BUDGET, check("compatibility", RequirementStatus.MEETS))).isEqualTo(RECOMMENDED);
        assertThat(meets).hasSize(1);
    }

    @Test void expiredCatalogPriceIsNotUsedForBudgetButExplicitBelowStillWins() {
        var stale = offer("100", CatalogProperties.VERSION, Instant.now().minus(Duration.ofHours(100)));
        assertThat(DiscoveryRanking.group(stale, List.of(), BUDGET)).isEqualTo(UNKNOWN);
        var staleOverBudget = offer("999999", CatalogProperties.VERSION, Instant.now().minus(Duration.ofHours(100)));
        assertThat(DiscoveryRanking.group(staleOverBudget, List.of(), BUDGET)).isEqualTo(UNKNOWN);
        assertThat(DiscoveryRanking.group(stale, List.of(check("anc", RequirementStatus.BELOW)), BUDGET)).isEqualTo(BELOW);
        var freshCatalog = offer("100000", CatalogProperties.VERSION, Instant.now().minus(Duration.ofHours(1)));
        assertThat(DiscoveryRanking.group(freshCatalog, List.of(), BUDGET)).isEqualTo(RECOMMENDED);
        // 외부 탐색 정책의 offer는 카탈로그 가격 수명을 적용하지 않는다.
        var oldOfficial = offer("100000", OfficialStorePolicy.VERSION, Instant.now().minus(Duration.ofDays(30)));
        assertThat(DiscoveryRanking.group(oldOfficial, List.of(), BUDGET)).isEqualTo(RECOMMENDED);
    }

    @Test void catalogGroupTreatsMissingOfferAsUnknownUnlessAConditionIsBelow() {
        assertThat(DiscoveryRanking.catalogGroup(null, List.of(), BUDGET, null)).isEqualTo(UNKNOWN);
        assertThat(DiscoveryRanking.catalogGroup(null, List.of(check("anc", RequirementStatus.MEETS)), BUDGET, null)).isEqualTo(UNKNOWN);
        assertThat(DiscoveryRanking.catalogGroup(null, List.of(check("anc", RequirementStatus.BELOW)), BUDGET, null)).isEqualTo(BELOW);
        assertThat(DiscoveryRanking.catalogGroup(null, List.of(), BUDGET, check("compatibility", RequirementStatus.BELOW))).isEqualTo(BELOW);
        var fresh = offer("100000", CatalogProperties.VERSION, Instant.now());
        assertThat(DiscoveryRanking.catalogGroup(fresh, List.of(), BUDGET, check("compatibility", RequirementStatus.MEETS))).isEqualTo(RECOMMENDED);
        assertThat(DiscoveryRanking.catalogGroup(fresh, List.of(), new BigDecimal("99999"), null)).isEqualTo(BELOW);
    }

    @ParameterizedTest @EnumSource(RequirementStatus.class)
    void groupIsADeterministicCategoryNotAScore(RequirementStatus status) {
        var checks = List.of(check("anc", status));
        var first = DiscoveryRanking.group(official("150000"), checks, BUDGET);
        for (int i = 0; i < 3; i++) assertThat(DiscoveryRanking.group(official("150000"), checks, BUDGET)).isEqualTo(first);
        assertThat(first).isEqualTo(switch (status) { case MEETS -> RECOMMENDED; case BELOW -> BELOW; case UNKNOWN -> UNKNOWN; });
    }

    @Test void priceOrderIsDeterministicWithNameAndIdTieBreakersAndMissingPriceLast() {
        var decision = UUID.randomUUID();
        var cheap = candidate(decision, "Buds Z", official("90000"));
        var tieB = candidate(decision, "Buds B", official("100000"));
        var tieA = candidate(decision, "Buds A", official("100000.00"));
        var noPrice = candidate(decision, "Buds 0", null);
        var sameNameFirst = candidate(decision, "Buds A", official("100000"));
        var ids = new ArrayList<>(List.of(tieA, sameNameFirst)); ids.sort(Comparator.comparing(CandidateSuggestion::id));
        var expected = List.of(cheap, ids.get(0), ids.get(1), tieB, noPrice);
        var input = new ArrayList<>(List.of(noPrice, tieB, sameNameFirst, tieA, cheap));
        for (long seed = 0; seed < 5; seed++) {
            Collections.shuffle(input, new Random(seed));
            assertThat(input.stream().sorted(DiscoveryRanking.byPrice()).toList()).containsExactlyElementsOf(expected);
        }
    }

    private static CandidateSuggestion candidate(UUID decision, String name, OfficialOffer offer) {
        var candidate = new CandidateSuggestion(decision, name, "https://qcystore.co.kr/product/x/1/", "", "test", Instant.EPOCH);
        if (offer != null) candidate.catalogSnapshot("id:" + name, offer);
        return candidate;
    }
}
