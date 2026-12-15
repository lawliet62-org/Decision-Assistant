package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static com.decisionassistant.guidance.CatalogProduct.BrandStatus.*;
import static com.decisionassistant.guidance.CatalogProduct.ReviewCycle.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;

/** BR-CAT-02·03: 등록 revision, 가격 수명, 사양 재확인의 경계. */
class CatalogProductTest {
    private static final Instant CHECKED = Instant.parse("2026-10-06T01:00:00Z");
    private static final String URL = "https://qcystore.co.kr/product/detail.html?product_no=633";
    private static final String OTHER_URL = "https://qcystore.co.kr/product/detail.html?product_no=634";
    private static final String REVISION_REQUIRED = "카탈로그 수정 시 revision을 올려야 합니다.";

    private static CatalogProduct.Fact fact(String name, String value, CatalogProduct.ReviewCycle cycle) {
        return new CatalogProduct.Fact(new ProductFact(name, value, "https://www.qcy.com/products/t13", name + " " + value, CHECKED, "UNREVIEWED"), cycle);
    }
    private static final List<CatalogProduct.Fact> FACTS = List.of(fact("ANC 지원", "지원", HARDWARE), fact("호환성", "Android", SOFTWARE));
    private static CatalogProduct product() {
        var p = new CatalogProduct("qcy-test");
        p.register(1, "QCY T13", URL, "qcy:test", FACTS, true, "QCY", KNOWN);
        return p;
    }
    private static OfficialProduct observation(String policyVersion) {
        return new OfficialProduct("QCY T13", "qcy:test", new OfficialOffer(URL, "QCY 공식몰", BigDecimal.valueOf(30000), "KRW",
                "https://qcystore.co.kr/a.jpg", CHECKED, "판매가", policyVersion), "설명", "판매가 30,000원");
    }

    @Test void newProductStartsWithoutPriceSeedOrFacts() {
        var p = new CatalogProduct("new");
        assertThat(p.usableOffer()).isNull();
        assertThat(p.priceQuote()).isNull();
        assertThat(p.revision()).isZero();
        assertThat(p.facts()).isEmpty();
        assertThat(p.usableFacts(CHECKED)).isEmpty();
    }

    @Test void observedOfferIsStoredUnderCatalogPolicyWithAllObservedFields() {
        var p = product();
        p.observed(observation(OfficialStorePolicy.VERSION));
        // 72시간 만료 판정(DiscoveryRanking)은 catalog-v1 정책 버전에 의존한다.
        assertThat(p.usableOffer()).isEqualTo(new OfficialOffer(URL, "QCY 공식몰", BigDecimal.valueOf(30000), "KRW",
                "https://qcystore.co.kr/a.jpg", CHECKED, "판매가", CatalogProperties.VERSION));
        assertThat(p.priceQuote()).isEqualTo("판매가 30,000원");
    }

    @Test void productRejectionWithholdsPriceUntilNextVerifiedObservation() {
        var p = product();
        p.observed(observation(OfficialStorePolicy.VERSION));
        p.rejected("COLLECTION_FAILED");
        assertThat(p.usableOffer()).as("통신 실패는 마지막 관측을 보존").isNotNull();
        for (var outcome : List.of("UNAVAILABLE", "MODEL_MISMATCH", "PRICE_CONTEXT_MISSING")) {
            p.observed(observation(OfficialStorePolicy.VERSION));
            p.rejected(outcome);
            assertThat(p.usableOffer()).as(outcome).isNull();
        }
        p.observed(observation(OfficialStorePolicy.VERSION));
        assertThat(p.usableOffer()).isNotNull();
        var empty = product();
        empty.rejected("COLLECTION_FAILED");
        assertThat(empty.usableOffer()).isNull();
    }

    static Stream<Arguments> sameRevisionChanges() {
        return Stream.of(
                Arguments.of("name", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T14", URL, "qcy:test", FACTS, true, "QCY", KNOWN)),
                Arguments.of("purchaseUrl", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", OTHER_URL, "qcy:test", FACTS, true, "QCY", KNOWN)),
                Arguments.of("identity", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:other", FACTS, true, "QCY", KNOWN)),
                Arguments.of("facts value", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:test",
                        List.of(fact("ANC 지원", "미지원", HARDWARE), FACTS.get(1)), true, "QCY", KNOWN)),
                Arguments.of("facts order", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:test",
                        List.of(FACTS.get(1), FACTS.get(0)), true, "QCY", KNOWN)),
                Arguments.of("facts cycle", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:test",
                        List.of(FACTS.get(0), fact("호환성", "Android", HARDWARE)), true, "QCY", KNOWN)),
                Arguments.of("active", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:test", FACTS, false, "QCY", KNOWN)),
                Arguments.of("brandName", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:test", FACTS, true, "QCY Korea", KNOWN)),
                Arguments.of("brandStatus", (Consumer<CatalogProduct>) p -> p.register(1, "QCY T13", URL, "qcy:test", FACTS, true, null, UNVERIFIED)));
    }

    @ParameterizedTest(name = "{0}") @MethodSource("sameRevisionChanges")
    void sameRevisionCannotChangeAnyRegisteredField(String field, Consumer<CatalogProduct> change) {
        var p = product();
        p.observed(observation(CatalogProperties.VERSION));
        assertThatThrownBy(() -> change.accept(p)).isInstanceOf(IllegalArgumentException.class).hasMessage(REVISION_REQUIRED);
        assertThat(p.name()).isEqualTo("QCY T13");
        assertThat(p.purchaseUrl()).isEqualTo(URL);
        assertThat(p.expectedIdentity()).isEqualTo("qcy:test");
        assertThat(p.facts()).isEqualTo(FACTS);
        assertThat(p.brandName()).isEqualTo("QCY");
        assertThat(p.usableOffer()).isNotNull();
    }

    @Test void sameRevisionWithIdenticalContentKeepsPriceAndReviews() {
        var p = product();
        p.observed(observation(CatalogProperties.VERSION));
        p.reviewedFact(1, "호환성", CHECKED.plus(Duration.ofDays(20)));
        p.register(1, "QCY T13", URL, "qcy:test", List.copyOf(FACTS), true, " QCY ", KNOWN);
        assertThat(p.usableOffer()).isNotNull();
        assertThat(p.usableFacts(CHECKED.plus(Duration.ofDays(31)))).extracting(ProductFact::name).containsExactly("ANC 지원", "호환성");
    }

    @Test void urlOrIdentityChangeInvalidatesPriceButOtherRevisionsKeepIt() {
        var urlChanged = product();
        urlChanged.observed(observation(CatalogProperties.VERSION));
        urlChanged.register(2, "QCY T13", OTHER_URL, "qcy:test", FACTS, true, "QCY", KNOWN);
        assertThat(urlChanged.usableOffer()).isNull();
        assertThat(urlChanged.priceQuote()).isNull();

        var identityChanged = product();
        identityChanged.observed(observation(CatalogProperties.VERSION));
        identityChanged.register(2, "QCY T13", URL, "qcy:other", FACTS, true, "QCY", KNOWN);
        assertThat(identityChanged.usableOffer()).isNull();
        assertThat(identityChanged.priceQuote()).isNull();

        var renamed = product();
        renamed.observed(observation(CatalogProperties.VERSION));
        renamed.reviewedFact(1, "호환성", CHECKED.plus(Duration.ofDays(20)));
        renamed.register(2, "QCY T13 신형 표기", URL, "qcy:test", List.of(fact("ANC 지원", "지원", HARDWARE)), false, "QCY", KNOWN);
        assertThat(renamed.usableOffer()).isNotNull();
        assertThat(renamed.priceQuote()).isEqualTo("판매가 30,000원");
        assertThat(renamed.name()).isEqualTo("QCY T13 신형 표기");
        assertThat(renamed.revision()).isEqualTo(2);
        // 상위 revision은 이전 재확인 시각을 이어받지 않는다.
        renamed.register(3, "QCY T13 신형 표기", URL, "qcy:test", FACTS, true, "QCY", KNOWN);
        assertThat(renamed.usableFacts(CHECKED.plus(Duration.ofDays(31)))).extracting(ProductFact::name).containsExactly("ANC 지원");
    }

    @Test void lowerRevisionIsIgnoredEvenWhenItsBrandStateIsInvalid() {
        var p = product();
        p.observed(observation(CatalogProperties.VERSION));
        p.register(2, "Changed", URL, "qcy:test", FACTS, true, "QCY", KNOWN);
        p.register(1, "Old", OTHER_URL, "qcy:old", List.of(), false, null, null);
        p.register(1, "Old", OTHER_URL, "qcy:old", List.of(), false, null, UNBRANDED);
        assertThat(p.revision()).isEqualTo(2);
        assertThat(p.name()).isEqualTo("Changed");
        assertThat(p.purchaseUrl()).isEqualTo(URL);
        assertThat(p.expectedIdentity()).isEqualTo("qcy:test");
        assertThat(p.facts()).isEqualTo(FACTS);
        assertThat(p.brandStatus()).isEqualTo(KNOWN);
        assertThat(p.usableOffer()).isNotNull();
    }

    @Test void factReviewRequiresCurrentRevisionKnownSingleFactAndNonDecreasingTime() {
        var p = product();
        for (var invalid : List.<Runnable>of(() -> p.reviewedFact(2, "호환성", CHECKED), () -> p.reviewedFact(1, "호환성", null),
                () -> p.reviewedFact(1, "없는 항목", CHECKED)))
            assertThatThrownBy(invalid::run).isInstanceOf(IllegalArgumentException.class).hasMessage("사양 revision과 항목을 확인하세요.");
        assertThatThrownBy(() -> p.reviewedFact(1, "호환성", CHECKED.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("사양 확인 시각이 이전입니다.");
        var duplicate = new CatalogProduct("dup");
        duplicate.register(1, "QCY", URL, "qcy:dup", List.of(FACTS.get(1), fact("호환성", "iOS", SOFTWARE)), true, "QCY", KNOWN);
        assertThatThrownBy(() -> duplicate.reviewedFact(1, "호환성", CHECKED)).isInstanceOf(IllegalArgumentException.class);

        var latest = CHECKED.plus(Duration.ofDays(20));
        p.reviewedFact(1, "호환성", latest);
        p.reviewedFact(1, "호환성", CHECKED.plus(Duration.ofDays(10)));
        assertThat(p.usableFacts(latest.plus(Duration.ofDays(1))).get(1).fetchedAt()).isEqualTo(latest);
    }

    @Test void softwareFactExpiresExactlyThirtyDaysAfterItsLatestValidReview() {
        var p = product();
        var reviewed = CHECKED.plus(Duration.ofDays(10));
        p.reviewedFact(1, "호환성", reviewed);
        var due = reviewed.plus(Duration.ofDays(30));
        assertThat(p.usableFacts(due.minusSeconds(1))).extracting(ProductFact::name).containsExactly("ANC 지원", "호환성");
        assertThat(p.usableFacts(due)).extracting(ProductFact::name).containsExactly("ANC 지원");
        // 조회 시각보다 미래인 재확인은 무시하고 원래 확인 시각 기준으로 판정한다.
        assertThat(p.usableFacts(reviewed.minusSeconds(1)).get(1).fetchedAt()).isEqualTo(CHECKED);
        // 원래 시각과 같은 재확인은 기한을 늘리지 않는다.
        var same = product();
        same.reviewedFact(1, "호환성", CHECKED);
        assertThat(same.usableFacts(CHECKED.plus(Duration.ofDays(30)))).extracting(ProductFact::name).containsExactly("ANC 지원");
    }

    @Test void hardwareFactsStayUsableAndShowTheirReviewTime() {
        var p = product();
        var reviewed = CHECKED.plus(Duration.ofDays(5));
        p.reviewedFact(1, "ANC 지원", reviewed);
        var anc = p.usableFacts(CHECKED.plus(Duration.ofDays(400))).getFirst();
        assertThat(anc.name()).isEqualTo("ANC 지원");
        assertThat(anc.fetchedAt()).isEqualTo(reviewed);
        assertThat(anc.value()).isEqualTo("지원");
        assertThat(anc.verificationStatus()).isEqualTo("UNREVIEWED");
        assertThat(FACTS.get(0).reviewDueAt()).isEqualTo(CHECKED.plus(Duration.ofDays(90)));
        assertThat(FACTS.get(1).reviewDueAt()).isEqualTo(CHECKED.plus(Duration.ofDays(30)));
    }

    @Test void catalogPriceStatusFollowsTheSeventyTwoHourLifetime() {
        var now = Instant.now();
        assertThat(CatalogDiscovery.priceStatus(null)).isEqualTo("UNVERIFIED");
        assertThat(CatalogDiscovery.priceStatus(offerAt(now.minus(Duration.ofHours(1))))).isEqualTo("VERIFIED");
        assertThat(CatalogDiscovery.priceStatus(offerAt(now.minus(Duration.ofHours(73))))).isEqualTo("EXPIRED");
        assertThat(CatalogDiscovery.priceStatus(offerAt(now.plus(Duration.ofHours(1))))).as("미래 관측 시각").isEqualTo("EXPIRED");
        assertThat(CatalogDiscovery.fresh(offerAt(null), CHECKED)).isFalse();
        assertThat(CatalogDiscovery.fresh(offerAt(CHECKED), CHECKED)).isTrue();
    }

    private static OfficialOffer offerAt(Instant at) {
        return new OfficialOffer(URL, "QCY 공식몰", BigDecimal.TEN, "KRW", null, at, "판매가", CatalogProperties.VERSION);
    }
}
