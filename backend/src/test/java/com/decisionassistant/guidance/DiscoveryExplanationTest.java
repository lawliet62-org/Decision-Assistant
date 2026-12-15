package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;

class DiscoveryExplanationTest {
    private static final String NO_PRICE = "72시간 안에 확인한 판매가가 없어 예산 충족 여부를 판정하지 않았습니다.";
    private static final String URL = "https://qcystore.co.kr/product/a/1/";

    private static DiscoveryInput input(List<String> uses, String budget) {
        return new DiscoveryInput("무선 이어폰", uses, budget == null ? null : new BigDecimal(budget), null, List.of(), List.of(), List.of());
    }
    private static OfficialOffer offer(String price, String policy, Instant fetchedAt) {
        return new OfficialOffer(URL, "QCY 공식몰", new BigDecimal(price), "KRW", null, fetchedAt, "판매가", policy);
    }
    private static OfficialOffer official(String price) { return offer(price, OfficialStorePolicy.VERSION, Instant.now()); }
    private static ProductFact fact(String name, String value) {
        return new ProductFact(name, value, URL, name + " " + value, Instant.EPOCH, "UNREVIEWED");
    }
    private static RequirementCheck meets(String id, String label, String required) {
        return new RequirementCheck(id, label, required, RequirementStatus.MEETS, List.of(), null);
    }

    @Test void missingOrExpiredPriceIsNotJudgedAgainstBudget() {
        assertThat(DiscoveryExplanation.explain(input(null, "100000"), null, List.of(), List.of(), null))
                .isEqualTo(NO_PRICE).doesNotContain("공식 판매가", "예산 이내", "초과");
        var stale = offer("100", CatalogProperties.VERSION, Instant.now().minus(Duration.ofHours(73)));
        assertThat(DiscoveryExplanation.explain(input(List.of(), "100000"), stale, List.of(), List.of(), null)).isEqualTo(NO_PRICE);
        var fresh = offer("100", CatalogProperties.VERSION, Instant.now().minus(Duration.ofHours(1)));
        assertThat(DiscoveryExplanation.explain(input(List.of(), "100000"), fresh, List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 100원입니다. 선택한 예산 이내입니다.");
    }

    @Test void budgetSentenceUsesInclusiveBoundaryAndOmitsMissingBudget() {
        assertThat(DiscoveryExplanation.explain(input(List.of(), "100000"), official("100000.00"), List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 100000원입니다. 선택한 예산 이내입니다.");
        assertThat(DiscoveryExplanation.explain(input(List.of(), "100000"), official("100001"), List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 100001원입니다. 선택한 예산을 초과합니다.");
        assertThat(DiscoveryExplanation.explain(input(List.of(), null), official("99000.50"), List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 99000.5원입니다.");
    }

    @ParameterizedTest @EnumSource(UnknownReason.class)
    void unknownReasonsAreDistinguished(UnknownReason reason) {
        var check = new RequirementCheck("memory", "메모리", "16GB 이상", RequirementStatus.UNKNOWN, List.of(), reason);
        var text = DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(), List.of(check), null);
        assertThat(text).startsWith("메모리(16GB 이상) 여부를 " + switch (reason) {
            case CONFLICT -> "근거가 상충하여 확인하지 못했습니다.";
            case AMBIGUOUS -> "근거의 표현이 모호하여 확인하지 못했습니다.";
            case MISSING -> "수집 근거로 확인하지 못했습니다.";
        });
    }

    @Test void belowListsDistinctCollectedValuesOrNoneAndRequiredSupportUsesLabelOnly() {
        var withValues = new RequirementCheck("memory", "메모리", "16GB 이상", RequirementStatus.BELOW,
                List.of(fact("메모리", "8GB"), fact("메모리", "8GB"), fact("메모리", "4GB")), null);
        assertThat(DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(), List.of(withValues), null))
                .startsWith("요청 조건 메모리(16GB 이상)에 미달합니다 (수집값 8GB / 4GB).");
        var support = new RequirementCheck("anc", "ANC 지원", "지원 필수", RequirementStatus.BELOW, List.of(), null);
        assertThat(DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(), List.of(support), null))
                .startsWith("요청 조건 ANC 지원에 미달합니다. ");
    }

    @Test void verifiedConditionsAreListedAfterPriceIncludingCompatibility() {
        var compatibility = meets("compatibility", "Android 기본 연결", "지원 필수");
        var text = DiscoveryExplanation.explain(input(List.of(), null), official("1000"),
                List.of(), List.of(meets("anc", "ANC 지원", "지원 필수"), meets("memory", "메모리", "16GB 이상")), compatibility);
        assertThat(text).isEqualTo("확인 시점의 공식 판매가는 1000원입니다. ANC 지원, 메모리 16GB 이상, Android 기본 연결의 지원·충족 근거가 있습니다.");
    }

    @Test void useSentencesFollowOnlyTheMatchingVerifiedFeature() {
        var anc = meets("anc", "ANC 지원", "지원 필수");
        var pen = meets("pen", "펜 지원", "지원 필수");
        var refresh = meets("refreshRate", "주사율", "120Hz 이상");
        assertThat(DiscoveryExplanation.explain(input(List.of("출퇴근", "음악"), null), official("1"), List.of(), List.of(anc), null))
                .contains("ANC는 출퇴근 중 주변 소음 감소").doesNotContain("용도에서의 실제 성능");
        assertThat(DiscoveryExplanation.explain(input(List.of("음악"), null), official("1"), List.of(), List.of(anc), null))
                .endsWith("음악 용도에서의 실제 성능·사용감은 확인하지 못했습니다.").doesNotContain("ANC는");
        assertThat(DiscoveryExplanation.explain(input(List.of("그림"), null), official("1"), List.of(), List.of(pen), null))
                .contains("전용 펜 지원은 필기·그림 입력").doesNotContain("용도에서의 실제 성능");
        assertThat(DiscoveryExplanation.explain(input(List.of("필기"), null), official("1"), List.of(), List.of(pen), null))
                .contains("전용 펜 지원은 필기·그림 입력");
        assertThat(DiscoveryExplanation.explain(input(List.of("게임"), null), official("1"), List.of(), List.of(refresh), null))
                .contains("게임의 실제 프레임 성능을 보장하지 않습니다").doesNotContain("용도에서의 실제 성능");
        var unknownAnc = new RequirementCheck("anc", "ANC 지원", "지원 필수", RequirementStatus.UNKNOWN, List.of(), UnknownReason.MISSING);
        assertThat(DiscoveryExplanation.explain(input(List.of("출퇴근"), null), official("1"), List.of(), List.of(unknownAnc), null))
                .doesNotContain("ANC는").contains("출퇴근 용도에서의 실제 성능·사용감은 확인하지 못했습니다.");
    }

    @Test void nullOrEmptyUsesAddNoUseSentenceButCallAndWorkoutAddAWarning() {
        assertThat(DiscoveryExplanation.explain(input(null, null), official("1"), List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 1원입니다.");
        assertThat(DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 1원입니다.");
        assertThat(DiscoveryExplanation.explain(input(List.of("운동", "통화"), null), official("1"), List.of(), List.of(), null))
                .isEqualTo("확인 시점의 공식 판매가는 1원입니다. 운동·통화 용도에서의 실제 성능·사용감은 확인하지 못했습니다. "
                        + "통화 품질·운동 중 착용 안정성은 별도 확인이 필요합니다.");
    }

    @Test void appFactsAddAPointerButOtherFactsDoNot() {
        assertThat(DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(fact("무게", "5 g")), List.of(), null))
                .doesNotContain("전용 앱");
        for (var name : List.of("전용 앱", "기기별 추가 기능"))
            assertThat(DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(fact(name, "iOS")), List.of(), null))
                    .endsWith("전용 앱·추가 기능의 지원 범위와 제약은 아래 사양 근거를 확인하세요.");
    }

    @Test void longExplanationsAreNotTruncated() {
        var checks = new ArrayList<RequirementCheck>();
        for (int i = 0; i < 40; i++) checks.add(new RequirementCheck("c" + i, "조건" + i, "값" + i, RequirementStatus.UNKNOWN, List.of(), UnknownReason.MISSING));
        var text = DiscoveryExplanation.explain(input(List.of(), null), official("1"), List.of(), checks, null);
        assertThat(text).contains("조건0(값0)", "조건39(값39)").endsWith("확인 시점의 공식 판매가는 1원입니다.");
    }
}
